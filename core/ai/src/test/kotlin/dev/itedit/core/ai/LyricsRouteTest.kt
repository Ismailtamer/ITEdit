package dev.itedit.core.ai

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsRouteTest {
    @BeforeTest fun reset() = GeminiSearch.resetBlocks()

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

    @Test fun lrclibRejectsRightTitleWrongLyrics() {
        val bad = """[{"trackName":"اذكر الايام يا حلو الهوى","artistName":"فيروز","plainLyrics":"اسمع موسيقى\nالهوى هوايا\n706.9 إستماع K\nالهوى هوايا ابني لك قصر عالي"}]"""
        val good = """[{"trackName":"جادك الغيث","artistName":"فيروز","plainLyrics":"أذكر الأيام يا حلو الهوى\nفي ليالي الغاب عند الجدول"}]"""
        val clues = listOf("أذكر الأيام يا حلو الهوى فيروز")
        assertNull(LyricsRoute.lrclib({ HttpResponse(200, bad) }, "q", clues))
        assertEquals("جادك الغيث", LyricsRoute.lrclib({ HttpResponse(200, good) }, "q", clues)?.title)
    }

    @Test fun groqRetriesWithBareToolOn400AndReportsItsMessage() {
        val bodies = mutableListOf<String>()
        val t = HttpTransport { c ->
            if (c.url.contains("groq")) { bodies += c.body; HttpResponse(400, """{"error":{"message":"tool_choice not supported"}}""") } else HttpResponse(404, "{}")
        }
        val (hit, notes) = LyricsRoute.search(t, null, groq, req, memory = false, parse = parse)
        assertNull(hit)
        assertEquals(2, bodies.size)
        assertTrue("tool_choice" in bodies[0] && "tool_choice" !in bodies[1])
        assertTrue(notes.single().contains("tool_choice not supported"))
    }

    @Test fun tavilyPagesAreReadByAFreeEngine() {
        val tavily = ProviderConfig(AiProvider.TAVILY, true, "tvly-k")
        val pages = """{"results":[{"title":"t","url":"https://x.test/a","content":"short","raw_content":"سطر أول\nسطر ثان"}]}"""
        var readerPrompt = ""
        val t = HttpTransport { c ->
            when {
                c.url.contains("tavily") -> HttpResponse(200, pages)
                c.url.contains("groq") -> { readerPrompt = c.body; HttpResponse(200, chat(found)) }
                else -> HttpResponse(404, "{}")
            }
        }
        val (hit, _) = LyricsRoute.search(t, null, null, req, memory = false, tavily = tavily, readers = listOf(groq), query = "موشح lyrics", parse = parse)
        assertEquals(LyricsRoute.Via.TAVILY, hit?.via)
        assertTrue("PAGES" in readerPrompt && "سطر" in readerPrompt)
    }

    @Test fun tavilyIsSkippedWithoutAReaderOrQuery() {
        val tavily = ProviderConfig(AiProvider.TAVILY, true, "tvly-k")
        var called = false
        val t = HttpTransport { called = true; HttpResponse(404, "{}") }
        LyricsRoute.search(t, null, null, req, memory = false, tavily = tavily, readers = emptyList(), query = "q", parse = parse)
        assertTrue(!called)
    }

    @Test fun parsesTavilyResultsPreferringRawContent() {
        val p = LyricsRoute.parseTavily("""{"results":[{"title":"a","url":"u","content":"snip","raw_content":"full text"},{"title":"b","url":"v","content":"only snippet"},{"title":"c","url":"w","content":""}]}""")
        assertEquals(listOf("full text", "only snippet"), p.map { it.text })
    }

    @Test fun tavilyIsNotAChatEngine() {
        assertTrue(!AiProvider.TAVILY.chat && EngineSetup.fields(AiProvider.TAVILY) == listOf(EngineSetup.Field.KEY))
    }

    @Test fun groundingLinksSurviveARefusal() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"I cannot give the full lyrics."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://x.test/a","title":"x.test"}},{"web":{"uri":"https://x.test/a","title":"dup"}}]}}]}"""
        assertEquals(listOf("x.test" to "https://x.test/a"), ProviderCalls.groundingLinks(body))
    }
}
