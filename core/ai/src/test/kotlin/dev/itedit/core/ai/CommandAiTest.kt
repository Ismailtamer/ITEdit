package dev.itedit.core.ai

import dev.itedit.core.project.EditSteps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandAiTest {

    @Test
    fun `parses known steps from a fenced reply and drops unknown ones`() {
        val reply = """
            ```json
            {"steps":[{"id":"remove_silences"},{"id":"remove_fillers","tics":true},{"id":"make_it_viral"},
              {"id":"caption_style","color":"yellow","position":"top","bold":true,"size":"huge"}],
             "unsupported":["add fireworks"]}
            ```
        """.trimIndent()
        val plan = CommandAi.parse(reply)!!
        assertEquals(
            listOf(
                EditSteps.RemoveSilences,
                EditSteps.RemoveFillers(true),
                EditSteps.CaptionLook(color = 0xFFFFE14D.toInt(), position = 0.12f, bold = true),
            ),
            plan.steps,
        )
        assertEquals(listOf("add fireworks"), plan.unsupported)
    }

    @Test
    fun `a caption step with no usable value is dropped and non json is rejected`() {
        assertEquals(emptyList(), CommandAi.parse("""{"steps":[{"id":"caption_style","color":"nope"}]}""")!!.steps)
        assertNull(CommandAi.parse("Sorry, I can't help"))
    }

    @Test
    fun `colors accept names and hex`() {
        assertEquals(0xFFFFD400.toInt(), CommandAi.color("#ffd400"))
        assertEquals(0x80FFD400.toInt(), CommandAi.color("#80FFD400"))
        assertNull(CommandAi.color("#12"))
        assertNull(CommandAi.color(null))
    }

    @Test
    fun `parses transitions beats and sentence cuts, and numbers the transcript`() {
        val plan = CommandAi.parse(
            """{"steps":[{"id":"transitions","kind":"zoom_in"},{"id":"transitions","kind":"nope"},{"id":"transitions","kind":"fade"},{"id":"snap_to_beats"},
               {"id":"cut_sentences","numbers":[4,2,2,0]},{"id":"cut_sentences","numbers":[]}]}""",
        )!!
        assertEquals(
            listOf(EditSteps.Transitions(dev.itedit.core.timeline.TransitionKind.ZOOM_IN), EditSteps.Transitions(dev.itedit.core.timeline.TransitionKind.FADE_BLACK), EditSteps.SnapToBeats, EditSteps.CutSentences(listOf(2, 4))),
            plan.steps,
        )
        assertEquals(true, CommandAi.request("cut it", listOf("Hello.", "Bye.")).prompt.endsWith("1. Hello.\n2. Bye.\n"))
    }
}
