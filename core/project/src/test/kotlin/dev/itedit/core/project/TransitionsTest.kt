package dev.itedit.core.project

import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        assertFailsWith<EditException> { Edits.setTransition(t, "c1", Transition(TransitionKind.FADE_BLACK)) }
        assertNull(Edits.nextAdjacent(t, "c1"))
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
}
