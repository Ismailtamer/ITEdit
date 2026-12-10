package dev.itedit.core.ai

import dev.itedit.core.project.RoughCut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoughCutAiTest {
    private val phrases = listOf(
        RoughCut.Phrase("a", 0, 3, "we went to the sea."),
        RoughCut.Phrase("a", 4, 9, "it was cold and windy"),
        RoughCut.Phrase("b", 0, 2, "but it was fun"),
    )

    @Test
    fun requestNumbersLinesAndPhrasesByClip() {
        val r = RoughCutAi.request(listOf("We went to the beach.", "It was freezing."), phrases, mapOf("a" to "Beach.mp4"))
        assertTrue("1| We went to the beach." in r.prompt)
        assertTrue("Clip \"Beach.mp4\":\n1| we went to the sea.\n2| it was cold" in r.prompt)
        assertTrue("Clip \"b\":\n3| but it was fun" in r.prompt)
        val big = List(3_000) { RoughCut.Phrase("a", it, it, "word word word") }
        assertTrue(RoughCutAi.request(listOf("x"), big, emptyMap()).prompt.length < RoughCutAi.MAX_TRANSCRIPT_CHARS + 200)
    }

    @Test
    fun parsesRangesSinglesAndNone() {
        val reply = "Here you go:\n1| 1\n**2**| 2-3\n3| none\n4| 1\n2: 9"
        assertEquals(mapOf(0 to 0..0, 1 to 1..2), RoughCutAi.parse(reply, beats = 3, phrases = 3))
    }

    @Test
    fun mergeAddsAiTakesWithoutDuplicates() {
        val take = { id: String, from: Long, ai: Boolean -> RoughCut.Take(id, from, from + 1_000, "", 1, 1, 2, ai) }
        val plan = listOf(RoughCut.Beat(0, "x", emptyList()), RoughCut.Beat(1, "y", listOf(take("a", 0, false))))
        val merged = RoughCutAi.merge(plan, mapOf(0 to take("a", 5_000, true), 1 to take("a", 500, true)))
        assertTrue(merged[0].takes.single().byAi)
        assertEquals(1, merged[1].takes.size)
    }
}
