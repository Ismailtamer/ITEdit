package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AnchorTest {
    private val sec = US_PER_SECOND
    private fun timeline() = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 4 * sec), Clip("b", "m", 4 * sec, 0, 4 * sec))),
            Track("o1", TrackKind.OVERLAY, listOf(Clip("pip", "p", 5 * sec, 0, sec))),
            Track("a1", TrackKind.AUDIO, listOf(Clip("sfx", "s", 4 * sec + sec / 2, 0, sec))),
        ),
        frameRate = FrameRate.FPS_30,
    )
    private fun Timeline.start(id: String) = findClip(id).second.startUs

    @Test fun anchoredClipsFollowReorderAndMove() {
        var t = Edits.setAnchor(timeline(), "pip", null)
        t = Edits.setAnchor(t, "sfx", null)
        assertEquals("b", t.findClip("pip").second.anchorId)
        // Clip b moves to the front: it now starts at 0, so its layers shift by -4 s.
        val r = Edits.reorder(t, "b", 0)
        assertEquals(sec, r.start("pip"))
        assertEquals(sec / 2, r.start("sfx"))
        // An unanchored clip stays.
        val u = Edits.reorder(Edits.setAnchor(t, "pip", null, unlink = true), "b", 0)
        assertEquals(5 * sec, u.start("pip"))
    }

    @Test fun mainClipsCannotBeAnchoredAndGapsNeedAClip() {
        assertFailsWith<EditException> { Edits.setAnchor(timeline(), "a", null) }
        val far = Edits.move(timeline(), "pip", 20 * sec)
        assertFailsWith<EditException> { Edits.setAnchor(far, "pip", null) }
    }

    @Test fun deletedAnchorUnlinksOnNextMove() {
        var t = Edits.setAnchor(timeline(), "pip", null)
        t = Edits.setRipple(t, false)
        t = Edits.delete(t, "b")
        t = Edits.move(t, "a", sec)
        assertNull(t.findClip("pip").second.anchorId)
        assertEquals(5 * sec, t.start("pip"))
    }
}
