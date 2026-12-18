package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.subtitle.SubtitleValidator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CaptionAiTest {

    private val cues = listOf(
        SubtitleCue(0, 1_000_000, "Hello"),
        SubtitleCue(1_000_000, 2_000_000, "World"),
    )

    @Test
    fun parseHandlesOversizedIndexWithoutThrowing() {
        val parsed = CaptionAi.parse(cues, "999999999999: Hello")
        assertFalse(parsed.ok)
        assertTrue(parsed.edited.isEmpty())
        assertTrue(parsed.changes.isEmpty())
        assertIs<SubtitleValidator.Problem.CountMismatch>(parsed.problems.single())

        val withExtra = CaptionAi.parse(cues, "1| Hi\n2| World\n999999999999| Stray")
        assertFalse(withExtra.ok)
        assertTrue(withExtra.edited.isEmpty())
        assertTrue(withExtra.changes.isEmpty())
        assertIs<SubtitleValidator.Problem.CountMismatch>(withExtra.problems.single())
    }

    @Test
    fun compareReturnsEmptyChangesWhenValidationFails() {
        val src = listOf(SubtitleCue(0, 1_000_000, "Hello"))
        val blank = CaptionAi.compare(src, listOf(src[0].copy(text = "   ")))
        assertFalse(blank.ok)
        assertTrue(blank.edited.isEmpty())
        assertTrue(blank.changes.isEmpty())
        assertIs<SubtitleValidator.Problem.EmptyText>(blank.problems.single())

        val shifted = CaptionAi.compare(src, listOf(src[0].copy(startUs = 250_000, text = "Updated")))
        assertFalse(shifted.ok)
        assertTrue(shifted.edited.isEmpty())
        assertTrue(shifted.changes.isEmpty())
        assertIs<SubtitleValidator.Problem.TimingChanged>(shifted.problems.single())
    }

    @Test
    fun compareReturnsDiffWhenValidationPasses() {
        val valid = CaptionAi.compare(cues, listOf(cues[0].copy(text = "Bonjour"), cues[1]))
        assertTrue(valid.ok)
        assertEquals(cues.size, valid.edited.size)
        assertEquals(listOf(CaptionAi.Change(0, "Hello", "Bonjour")), valid.changes)
    }
}
