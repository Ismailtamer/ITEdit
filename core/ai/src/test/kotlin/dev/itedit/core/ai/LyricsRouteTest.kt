package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsRouteTest {
    private val gemini = ProviderConfig(AiProvider.GEMINI, true, "k")
    private val groq = ProviderConfig(AiProvider.GROQ, true, "k")
    private val req = LyricsLookup.request("موشح", "")
    private val found = """{"found":true,"title":"t","artist":"a","lyrics":"س"}"""
    private fun gem(text: String) = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}}]}"""
    private fun chat(text: String) = """{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}}}]}"""

    private val parse = { t: String, s: List<String> -> LyricsLookup.parse(t, s) }

    @Test fun fallsToGroqWhenGeminiSearchFails() {
        val t = HttpTransport { c -> if (c.url.contains("groq")) HttpResponse(200, chat(found)) else HttpResponse(404, "{}") }
        val (hit, notes) = LyricsRoute.search(t, gemini, groq, req, parse = parse)
        assertEquals(LyricsRoute.Via.GROQ_SEARCH, hit?.via)
        assertTrue(notes.isNotEmpty())
    }

    @Test fun usesBetweenBeforeMemory() {
        val viaBetween = LyricsRoute.search({ HttpResponse(404, "{}") }, gemini, null, req, between = { LyricsRoute.Hit(LyricsLookup.Found("x", "", "l"), LyricsRoute.Via.LRCLIB) }, parse = parse).first
        assertEquals(LyricsRoute.Via.LRCLIB, viaBetween?.via)
    }

    @Test fun memoryIsLabelledAndNothingIsNull() {
        val memory = HttpTransport { c -> if (c.body.contains("google_search")) HttpResponse(404, "{}") else HttpResponse(200, gem(found)) }
        assertEquals(LyricsRoute.Via.MEMORY, LyricsRoute.search(memory, gemini, null, req, parse = parse).first?.via)
        assertNull(LyricsRoute.search({ HttpResponse(404, "{}") }, gemini, groq, req, parse = parse).first)
    }

    @Test fun groqCallUsesBrowserSearchOnGptOss() {
        val c = LyricsRoute.groqSearch(groq.copy(model = "llama-x"), req)
        assertTrue("browser_search" in c.body && "openai/gpt-oss-120b" in c.body)
    }

    @Test fun lrclibTakesFirstHitWithLyrics() {
        val body = """[{"trackName":"a","plainLyrics":""},{"trackName":"جادك الغيث","artistName":"s","plainLyrics":"سطر"}]"""
        val f = assertNotNull(LyricsRoute.lrclib({ HttpResponse(200, body) }, "جادك"))
        assertEquals("جادك الغيث", f.title)
        assertNull(LyricsRoute.lrclib({ HttpResponse(500, "") }, "x"))
    }
}
