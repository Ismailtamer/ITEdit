package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EditsTest {
    private val sec = US_PER_SECOND

    private fun sample(ripple: Boolean = true) = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(
                Clip("a", "m1", startUs = 0, sourceStartUs = 0, sourceEndUs = 4 * sec),
                Clip("b", "m2", startUs = 4 * sec, sourceStartUs = 0, sourceEndUs = 3 * sec),
            )),
            Track("a1", TrackKind.AUDIO, listOf(
                Clip("music", "m3", startUs = 5 * sec, sourceStartUs = 0, sourceEndUs = 10 * sec),
            )),
            Track("s1", TrackKind.SUBTITLE, listOf(
                Clip("cap", "srt", startUs = 6 * sec, sourceStartUs = 0, sourceEndUs = 1 * sec),
            ), locked = true),
        ),
        frameRate = FrameRate.FPS_30,
        rippleEnabled = ripple,
    )

    @Test fun splitSnapsToFrameAndPreservesSourceRange() {
        val t = Edits.split(sample(), "a", atUs = 2 * sec + 10_000, newClipId = "a2")
        val left = t.findClip("a").second
        val right = t.findClip("a2").second
        assertEquals(FrameRate.FPS_30.snap(2 * sec + 10_000), left.endUs)
        assertEquals(left.endUs, right.startUs)
        assertEquals(left.sourceEndUs, right.sourceStartUs)
        assertEquals(4 * sec, right.endUs)
    }

    @Test fun splitOutsideClipFails() {
        assertFailsWith<EditException> { Edits.split(sample(), "a", 5 * sec, "x") }
    }

    @Test fun deleteWithRippleShiftsUnlockedTracksOnly() {
        val t = Edits.delete(sample(), "a")
        assertEquals(0L, t.findClip("b").second.startUs)
        assertEquals(1 * sec, t.findClip("music").second.startUs)
        // Locked subtitle track did not move.
        assertEquals(6 * sec, t.findClip("cap").second.startUs)
    }

    @Test fun deleteWithoutRippleLeavesGap() {
        val t = Edits.delete(sample(ripple = false), "a")
        assertEquals(4 * sec, t.findClip("b").second.startUs)
        assertEquals(5 * sec, t.findClip("music").second.startUs)
    }

    @Test fun trimEndWithRippleKeepsDownstreamInSync() {
        val t = Edits.trimEnd(sample(), "a", deltaUs = -1 * sec)
        assertEquals(3 * sec, t.findClip("a").second.endUs)
        assertEquals(3 * sec, t.findClip("b").second.startUs)
        assertEquals(4 * sec, t.findClip("music").second.startUs)
    }

    @Test fun trimStartWithoutRippleMovesInPoint() {
        val t = Edits.trimStart(sample(ripple = false), "a", deltaUs = 1 * sec)
        val a = t.findClip("a").second
        assertEquals(1 * sec, a.startUs)
        assertEquals(1 * sec, a.sourceStartUs)
        assertEquals(4 * sec, a.endUs)
    }

    @Test fun lockedTrackRejectsEdits() {
        assertFailsWith<EditException> { Edits.delete(sample(), "cap") }
    }

    @Test fun moveRejectsOverlap() {
        assertFailsWith<EditException> { Edits.move(sample(), "b", newStartUs = 3 * sec) }
    }

    @Test fun duplicateRipplesDownstreamButNotLockedTracks() {
        val t = Edits.duplicate(sample(), "a", "a2")
        assertEquals(4 * sec, t.findClip("a2").second.startUs)
        assertEquals(8 * sec, t.findClip("b").second.startUs)
        assertEquals(9 * sec, t.findClip("music").second.startUs)
        assertEquals(6 * sec, t.findClip("cap").second.startUs)
    }

    @Test fun nudgeMovesByWholeFrames() {
        val t = Edits.nudge(sample(), "music", 3)
        assertEquals(FrameRate.FPS_30.timeOfFrame(153), t.findClip("music").second.startUs)
    }

    @Test fun setSpanSnapsAndRejectsOverlap() {
        val t = Edits.setTrackLocked(sample(), "s1", false)
        val moved = Edits.setSpan(t, "cap", 7 * sec + 10, 8 * sec + 20)
        val cap = moved.tracks.last().clips.single()
        assertEquals(7 * sec, cap.startUs)
        assertEquals(8 * sec, cap.endUs)
        assertFailsWith<EditException> { Edits.setSpan(t, "cap", 2 * sec, 2 * sec) }
        assertFailsWith<EditException> { Edits.setSpan(sample(), "cap", 0, sec) } // locked
    }
}
