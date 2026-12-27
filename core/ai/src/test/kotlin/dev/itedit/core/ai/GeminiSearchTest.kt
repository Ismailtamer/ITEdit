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
}
