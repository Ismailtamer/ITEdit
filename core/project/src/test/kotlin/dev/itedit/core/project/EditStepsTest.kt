package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EditStepsTest {
    private var n = 0
    private val ids = { "id${n++}" }
    private fun empty() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())

    @Test fun captionLookChangesOnlyTheNamedFields() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "Hi")), ids)
        val before = Captions.style(doc, "s1")
        val out = EditSteps.apply(doc, listOf(EditSteps.CaptionLook(color = 0xFFFFE14D.toInt(), bold = true)), ids) { emptyList() }
        val after = Captions.style(out, "s1")
        assertEquals(0xFFFFE14D.toInt(), after.color)
        assertEquals(true, after.bold)
        assertEquals(before.positionY, after.positionY)
    }

    @Test fun stepsThatCannotRunAreExplainedAndSkipped() {
        val doc = empty()
        assertNotNull(EditSteps.blocker(doc, EditSteps.CaptionLook(bold = true)))
        assertNotNull(EditSteps.blocker(doc, EditSteps.RemoveFillers()))
        assertNotNull(EditSteps.blocker(doc, EditSteps.RemoveSilences))
        assertEquals(doc, EditSteps.apply(doc, listOf(EditSteps.CaptionLook(bold = true), EditSteps.RemoveFillers()), ids) { emptyList() })
        val (withCaps, _) = Captions.import(doc, listOf(SubtitleCue(0, 1_000_000, "Hi")), ids)
        assertNull(EditSteps.blocker(withCaps, EditSteps.CaptionLook(bold = true)))
    }
}
