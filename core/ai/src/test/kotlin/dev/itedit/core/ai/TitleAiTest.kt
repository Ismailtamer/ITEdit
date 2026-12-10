package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TitleAiTest {
    @Test
    fun requestHoldsTranscriptWithinLimit() {
        val cues = List(2_000) { SubtitleCue(it * 1_000L, it * 1_000L + 900, "word\nline") }
        val r = TitleAi.request(cues, 4)
        assertTrue("suggest 4" in r.system)
        assertTrue(r.prompt.length <= TitleAi.MAX_TRANSCRIPT_CHARS + 20)
        assertTrue('\n' !in r.prompt.substringAfter('\n'))
    }

    @Test
    fun parsesNumberedBulletedAndQuotedLines() {
        val reply = """
            Here are some titles:
            1| Coffee in 60 seconds
            2. "Coffee in 60 seconds"
            - **Why I quit sugar**
            3) ${"x".repeat(80)}

            4| The one trick baristas hate
        """.trimIndent()
        assertEquals(listOf("Coffee in 60 seconds", "Why I quit sugar", "The one trick baristas hate"), TitleAi.parse(reply))
    }
}
