package dev.itedit.core.ai

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeminiSearchTest {
    @BeforeTest fun reset() = GeminiSearch.resetBlocks()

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

    @Test fun triesFree25ModelsThenKeyModels() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val transport = HttpTransport { c ->
            when {
                c.url.contains("/models?") -> HttpResponse(200, listing)
                c.url.contains("gemini-3.5-flash-lite") -> HttpResponse(200, "{}")
                c.url.contains("gemini-2.5-flash:") -> HttpResponse(429, "{}")
                else -> HttpResponse(404, "{}")
            }
        }
        val r = GeminiSearch.run(transport, config, AiRequest("s", "p"))
        assertTrue(r.ok != null)
        assertEquals(listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-3.5-flash-lite"), r.tried)
    }

    @Test fun stopsAtFirstFree25Success() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val r = GeminiSearch.run({ HttpResponse(200, "{}") }, config, AiRequest("s", "p"))
        assertEquals(listOf("gemini-2.5-flash-lite"), r.tried)
    }

    @Test fun failureNamesModelsAndBillingNextStep() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val r = GeminiSearch.run({ HttpResponse(404, "{}") }, config, AiRequest("s", "p"))
        val f = r.failure()
        assertTrue("gemini-2.5-flash-lite" in f && "billing" in f && "paste the lyrics" in f)
    }

    @Test fun remembersAFailedKeyThenRetriesAfterTheWait() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "key-x")
        var calls = 0
        val t = HttpTransport { calls++; HttpResponse(429, "{}") }
        var now = 0L
        GeminiSearch.clock = { now }
        try {
            GeminiSearch.run(t, config, AiRequest("s", "p"))
            val first = calls
            assertTrue(GeminiSearch.run(t, config, AiRequest("s", "p")).skipped)
            assertEquals(first, calls)
            now += 11 * 60_000L
            assertTrue(!GeminiSearch.run(t, config, AiRequest("s", "p")).skipped)
        } finally { GeminiSearch.clock = System::currentTimeMillis }
    }

    @Test fun plainRetriesA503ThenTriesAnotherModel() {
        val config = ProviderConfig(AiProvider.GEMINI, true, "k")
        val seen = mutableListOf<String>()
        val t = HttpTransport { c ->
            seen += c.url.substringAfter("models").substringBefore(":")
            when {
                c.url.contains("/models?") -> HttpResponse(200, """{"models":[{"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]}]}""")
                c.url.contains("gemini-3.5-flash-lite") -> HttpResponse(200, "{}")
                else -> HttpResponse(503, "{}")
            }
        }
        val r = GeminiSearch.plain(t, config, AiRequest("s", "p")) { }
        assertEquals(200, r?.code)
        assertEquals(2, seen.count { it.contains("gemini-flash-latest") })
    }
}
