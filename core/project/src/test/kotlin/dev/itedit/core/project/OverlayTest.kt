package dev.itedit.core.project

import dev.itedit.core.timeline.Crop
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OverlayTest {
    private val sec = 1_000_000L
    private fun ids(): () -> String { var n = 0; return { "c${n++}" } }
    private fun video(id: String, dur: Long) = MediaRef(id, MediaKind.VIDEO, "$id.mp4", "content://$id", durationUs = dur)
    private fun base(): ProjectDocument {
        val d = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        return ImportPlanner.place(d, listOf(video("main", 10 * sec)), 0) { "m0" }.document
    }

    @Test fun overlaysGoOnOverlayTracksAtPlayheadAndStackWhenBusy() {
        val ids = ids()
        val one = ImportPlanner.placeOverlay(base(), listOf(video("pip", 3 * sec)), 2 * sec, ids)
        val ov = one.document.timeline.tracks.filter { it.kind == TrackKind.OVERLAY }
        assertEquals(1, ov.size)
        val clip = ov[0].clips.single()
        assertEquals(2 * sec, clip.startUs)
        assertEquals(ImportPlanner.OVERLAY_SCALE, clip.props.scale.value)
        val two = ImportPlanner.placeOverlay(one.document, listOf(video("pip2", sec)), 3 * sec, ids)
        assertEquals(2, two.document.timeline.tracks.count { it.kind == TrackKind.OVERLAY })
        val audio = MediaRef("a", MediaKind.AUDIO, "a.mp3", "content://a", durationUs = sec)
        assertEquals(listOf(audio), ImportPlanner.placeOverlay(base(), listOf(audio), 0, ids).skipped)
    }

    @Test fun renderPlanPadsOverlayLanesToFullLength() {
        val doc = ImportPlanner.placeOverlay(base(), listOf(video("pip", 3 * sec)), 2 * sec, ids()).document
        val plan = RenderPlan.from(doc)
        assertEquals(10 * sec, plan.durationUs)
        val lane = plan.overlays.single()
        assertIs<RenderPlan.Segment.Gap>(lane[0])
        assertEquals(2 * sec, lane[0].durationUs)
        assertEquals(10 * sec, lane.sumOf { it.durationUs })
        assertTrue(RenderPlan.from(base()).overlays.isEmpty())
    }

    @Test fun overlayLongerThanMainPadsMain() {
        val doc = ImportPlanner.placeOverlay(base(), listOf(video("pip", 5 * sec)), 8 * sec, ids()).document
        val plan = RenderPlan.from(doc)
        assertEquals(13 * sec, plan.durationUs)
        assertEquals(13 * sec, plan.video.sumOf { it.durationUs })
    }

    @Test fun cropHelpers() {
        val c = Crop.centered(1f, 16f / 9f)
        assertEquals(1f, c.aspect(16f / 9f), 1e-4f)
        assertEquals(c.left, c.right)
        val tall = Crop.centered(9f / 16f, 1f)
        assertEquals(9f / 16f, tall.aspect(1f), 1e-4f)
        val tight = Crop.clamped(0.8f, 0f, 0.8f, 0f)
        assertEquals(Crop.MIN_KEEP, 1f - tight.left - tight.right, 1e-4f)
        assertFailsWith<IllegalArgumentException> { Crop(left = 0.6f, right = 0.6f) }
        val t = Edits.setCrop(base().timeline, "m0", c)
        assertEquals(c, t.tracks[0].clips[0].props.crop)
    }
}
