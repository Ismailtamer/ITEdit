package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals

class FrameShapeTest {
    private fun doc() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())

    @Test fun ratioChangeIsAnUndoStepThatRestoresTheOldRatio() {
        val start = doc()
        assertEquals(ExportSettings().aspect, FrameShape.of(start))
        var h = History(present = start).push(FrameShape.set(start, AspectRatio.PORTRAIT_9_16))
        assertEquals(AspectRatio.PORTRAIT_9_16, FrameShape.of(h.present))
        h = h.push(FrameShape.set(h.present, AspectRatio.SQUARE_1_1))
        h = h.undo()
        assertEquals(AspectRatio.PORTRAIT_9_16, FrameShape.of(h.present))
        h = h.undo()
        assertEquals(ExportSettings().aspect, FrameShape.of(h.present))
        h = h.redo().redo()
        assertEquals(AspectRatio.SQUARE_1_1, FrameShape.of(h.present))
    }

    @Test fun ratioChangeLeavesTheTimelineAlone() {
        val d = doc()
        assertEquals(d.timeline, FrameShape.set(d, AspectRatio.CINEMA_235).timeline)
    }
}
