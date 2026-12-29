package dev.itedit.core.ai

import dev.itedit.core.project.EditSteps
import dev.itedit.core.timeline.TransitionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfflineCommandsTest {
    private fun steps(s: String, sentences: List<String> = emptyList()) = OfflineCommands.parse(s, sentences).steps

    @Test
    fun `english pauses and fillers`() =
        assertEquals(listOf(EditSteps.RemoveSilences, EditSteps.RemoveFillers(false)), steps("Remove the pauses and the ums"))

    @Test
    fun `arabic pauses and hesitation`() =
        assertEquals(listOf(EditSteps.RemoveSilences, EditSteps.RemoveFillers(false)), steps("احذف الفراغات والتردد"))

    @Test
    fun `arabic caption colour and size`() =
        assertEquals(
            listOf(EditSteps.CaptionLook(color = 0xFFFFE14D.toInt(), size = 0.075f)),
            steps("اجعل الترجمة صفراء وكبيرة"),
        )

    @Test
    fun `english caption position, bold and highlight colour`() {
        assertEquals(listOf(EditSteps.CaptionLook(position = 0.12f, size = 0.075f)), steps("Captions at the top, large"))
        assertEquals(listOf(EditSteps.CaptionLook(highlight = 0xFFFF3B30.toInt(), bold = true)), steps("make caption highlight red and bold"))
    }

    @Test
    fun `transitions and beats`() =
        assertEquals(listOf(EditSteps.Transitions(TransitionKind.FADE_BLACK), EditSteps.SnapToBeats), steps("Add fade transitions and cut to the beat"))

    @Test
    fun `cut sentence about a word`() {
        val s = listOf("Hello everyone", "The price is ten dollars", "Thanks")
        assertEquals(listOf(EditSteps.CutSentences(listOf(2))), steps("Cut the sentence about the price", s))
        assertEquals(listOf(EditSteps.CutSentences(listOf(2))), steps("احذف الجملة عن الprice", s))
    }

    @Test
    fun `unknown request is reported`() {
        val p = OfflineCommands.parse("add fireworks")
        assertTrue(p.steps.isEmpty())
        assertEquals(listOf("add fireworks"), p.unsupported)
    }
}
