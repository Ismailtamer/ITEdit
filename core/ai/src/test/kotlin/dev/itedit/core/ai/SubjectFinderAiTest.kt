package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SubjectFinderAiTest {
    private val gemini = ProviderConfig(AiProvider.GEMINI, enabled = true, apiKey = "k")

    private fun reply(text: String) =
        """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]}}]}"""

    @Test fun requestCarriesTheImageAndKey() {
        val call = SubjectFinderAi.build(gemini, byteArrayOf(1, 2))
        assertTrue(call.url.endsWith(":generateContent"))
        assertEquals("k", call.headers["x-goog-api-key"])
        assertTrue("image/jpeg" in call.body && "box_2d" in call.body)
    }

    @Test fun parsesBoxesAndDropsJunk() {
        val c = SubjectFinderAi.parse(
            reply("""[{"label":"person","box_2d":[100,200,900,600]},{"label":"dot","box_2d":[0,0,5,5]},{"label":"x","box_2d":[1,2]}]"""),
        )!!
        assertEquals(1, c.size)
        assertEquals("person", c[0].label)
        assertEquals(0.2f, c[0].x0, 1e-4f)
        assertEquals(0.1f, c[0].y0, 1e-4f)
        assertEquals(0.6f, c[0].x1, 1e-4f)
    }

    @Test fun missingKeyAndBadReplyAreReported() {
        val none = runCatching { SubjectFinderAi.find({ HttpResponse(200, "") }, listOf(gemini.copy(apiKey = "")), byteArrayOf()) }
        assertTrue(none.exceptionOrNull()?.message?.contains("Gemini key") == true)
        assertEquals(null, SubjectFinderAi.parse("not json"))
    }
}
