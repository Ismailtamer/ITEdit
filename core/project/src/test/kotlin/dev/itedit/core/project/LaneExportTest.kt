package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaneExportTest {
    private val sec = 1_000_000L
    private fun video(id: String, dur: Long) = MediaRef(id, MediaKind.VIDEO, "$id.mp4", "content://$id", durationUs = dur)
    private fun doc(): ProjectDocument {
        val d = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val base = ImportPlanner.place(d, listOf(video("main", 10 * sec)), 0) { "m0" }.document
        return ImportPlanner.placeOverlay(base, listOf(video("pip", 3 * sec)), 2 * sec) { "c1" }.document
    }

    @Test fun listsLanesWithClipsInOrder() {
        val lanes = LaneExport.lanes(doc())
        assertEquals(listOf("Video 1", "Overlay 1"), lanes.map { it.label })
        assertEquals(10 * sec, lanes[0].durationUs)
        assertEquals(5 * sec, lanes[1].durationUs)
    }

    @Test fun overlayLaneExportsAloneAsMainVideo() {
        val d = doc()
        val overlay = LaneExport.lanes(d).first { it.kind == TrackKind.OVERLAY }
        val plan = RenderPlan.from(LaneExport.only(d, overlay.trackId))
        assertEquals(5 * sec, plan.durationUs)
        assertTrue(plan.overlays.isEmpty())
        assertTrue(plan.video.any { it is RenderPlan.Segment.Item })
    }

    @Test fun audioOnlySizeEstimateUsesAudioRate() {
        val m4a = ExportSettings(format = ExportFormat.M4A)
        assertEquals(192_000L * 10 / 8, m4a.estimatedBytes(10 * sec))
        assertEquals(1_536_000L * 10 / 8, ExportSettings(format = ExportFormat.WAV).estimatedBytes(10 * sec))
    }
}
