package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeminiSearchTest {
    private val listing = """{"models":[
        {"name":"models/gemini-2.5-flash-lite","supportedGenerationMethods":["generateContent"]},
        {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
        {"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},
        {"name":"models/gemini-3.1-flash-lite","supportedGenerationMethods":["generateContent"]},
        {"name":"models/gemini-3-pro-image-preview","supportedGenerationMethods":["generateContent"]},
        {"name":"models/gemini-3.5-flash-tts","supportedGenerationMethods":["generateContent"]},
        {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]}]}"""

    @Test fun picksNewestFlashLiteThenFlash() {
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite", "gemini-3.8-flash"), GeminiSearch.candidates(listing))
    }

    @Test fun fallsBackToListedModelOn404() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val seen = mutableListOf<String>()
        val transport = HttpTransport { c ->
            seen += c.url
            when {
                c.url.contains("/models?") -> HttpResponse(200, listing)
                c.url.contains("gemini-3.5-flash-lite") -> HttpResponse(200, "{}")
                else -> HttpResponse(404, "{}")
            }
        }
        val r = GeminiSearch.run(transport, config, AiRequest("s", "p"))
        assertTrue(r.ok != null)
        assertEquals("gemini-3.5-flash-lite", r.model)
        assertEquals(listOf("gemini-flash-latest", "gemini-3.5-flash-lite"), r.tried)
    }

    @Test fun failureNamesModelAndNextStep() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val r = GeminiSearch.run({ HttpResponse(404, "{}") }, config, AiRequest("s", "p"))
        assertTrue("gemini-flash-latest" in r.failure() && "AI > Engines" in r.failure())
    }
}
