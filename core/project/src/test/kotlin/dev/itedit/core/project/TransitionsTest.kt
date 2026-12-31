package dev.itedit.core.project

import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitionsTest {
    private val sec = 1_000_000L
    private fun video(id: String, dur: Long) = MediaRef(id, MediaKind.VIDEO, "$id.mp4", "content://$id", durationUs = dur)
    private fun doc(): ProjectDocument {
        val d = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        var n = 0
        return ImportPlanner.place(d, listOf(video("a", 2 * sec), video("b", 200_000)), 0) { "c${n++}" }.document
    }

    @Test fun transitionNeedsANextClipAndIsClampedToShortClips() {
        val d = doc()
        val t = Edits.setTransition(d.timeline, "c0", Transition(TransitionKind.SPIN, sec))
        val plan = RenderPlan.from(d.copy(timeline = t))
        val (a, b) = plan.video.filterIsInstance<RenderPlan.Segment.Item>()
        assertEquals(400_000L, a.transitionOut?.durationUs) // the 0.2 s clip limits each half to 0.2 s
        assertEquals(a.transitionOut, b.transitionIn)
        assertNull(a.transitionIn)
        assertNull(Edits.nextAdjacent(t, "c1"))
    }

    @Test fun headAndTailPlayTheWholeStyleOnOneClip() {
        val d = doc()
        var t = Edits.setTransition(d.timeline, "c1", Transition(TransitionKind.FADE_BLACK, 300_000))
        t = Edits.setHeadTransition(t, "c0", Transition(TransitionKind.ZOOM_IN, 500_000))
        // A head on a clip that follows another directly is ignored: the cut already has its own transition.
        t = Edits.setHeadTransition(t, "c1", Transition(TransitionKind.SPIN, 500_000))
        val (a, b) = RenderPlan.from(d.copy(timeline = t)).video.filterIsInstance<RenderPlan.Segment.Item>()
        assertEquals(Transition(TransitionKind.ZOOM_IN, 1_000_000), a.transitionIn) // doubled: both halves on this clip
        assertNull(a.transitionOut)
        assertNull(b.transitionIn)
        assertEquals(Transition(TransitionKind.FADE_BLACK, 400_000), b.transitionOut) // 0.2 s clip caps it
        assertEquals("c0", Edits.previousAdjacent(t, "c1")?.id)
    }

    @Test fun allCutsGetTheTransitionButTailsStay() {
        val d = doc()
        val tail = Transition(TransitionKind.FADE_BLACK, 800_000)
        var t = Edits.setTransition(d.timeline, "c1", tail)
        t = Edits.setTransitionAllCuts(t, "c1", Transition(TransitionKind.BLUR))
        val clips = t.tracks.first { it.clips.isNotEmpty() }.clips
        assertEquals(listOf(Transition(TransitionKind.BLUR), tail), clips.map { it.transitionOut })
        assertNull(Edits.setTransitionAllCuts(t, "c0", null).tracks.first { it.clips.isNotEmpty() }.clips[0].transitionOut)
    }

    @Test fun framesAreNeutralAtTheEndsAndPeakAtTheCut() {
        for (k in TransitionKind.entries) {
            for (p in listOf(0f, 1f)) {
                val f = TransitionMath.frame(k, p)
                val off = listOf(f.scale - 1f, f.rotation, f.dx, f.dy, f.light, f.blur, f.glitch)
                assertTrue(off.all { kotlin.math.abs(it) < 1e-5f }, "$k at $p: $f")
            }
        }
        assertEquals(-1f, TransitionMath.frame(TransitionKind.FADE_BLACK, 0.5f).light)
        assertEquals(1f, TransitionMath.frame(TransitionKind.BLUR, 0.5f).blur)
    }

    @Test fun shaderTransitionKeepsItsIdAndOldProjectsStillLoad() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val t = Transition(TransitionKind.GL, 800_000, "CrossZoom")
        assertEquals(t, json.decodeFromString(Transition.serializer(), json.encodeToString(Transition.serializer(), t)))
        assertNull(json.decodeFromString(Transition.serializer(), """{"kind":"SPIN","durationUs":500000}""").gl)
    }
}
