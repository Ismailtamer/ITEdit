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

    @Test fun deleteTextClipNeverShiftsOtherCues() {
        // Cue "c1" straddles the end of the deleted title; a ripple would push "c2" into it.
        val t = Timeline(
            tracks = listOf(
                Track("v1", TrackKind.VIDEO, listOf(Clip("v", "m1", startUs = 0, sourceStartUs = 0, sourceEndUs = 10 * sec))),
                Track("t1", TrackKind.TEXT, listOf(Clip("title", "txt", startUs = 1 * sec, sourceStartUs = 0, sourceEndUs = 2 * sec))),
                Track("s1", TrackKind.SUBTITLE, listOf(
                    Clip("c1", "srt", startUs = 2 * sec, sourceStartUs = 0, sourceEndUs = 2 * sec),
                    Clip("c2", "srt", startUs = 4 * sec, sourceStartUs = 0, sourceEndUs = 1 * sec),
                )),
            ),
        )
        val out = Edits.delete(t, "title")
        assertEquals(listOf<Clip>(), out.track("t1").clips)
        assertEquals(4 * sec, out.findClip("c2").second.startUs)
        assertEquals(0L, out.findClip("v").second.startUs)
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

    @Test fun nudgeOnTouchingClipsExplainsAndStopsAtNeighbours() {
        // Main track clips sit edge to edge: nudging into a neighbour is refused with a readable reason.
        assertEquals("No room: the clip touches the one after it", assertFailsWith<EditException> { Edits.nudge(sample(), "a", 1) }.message)
        assertEquals("No room: the clip touches the one before it", assertFailsWith<EditException> { Edits.nudge(sample(), "b", -1) }.message)
        assertEquals("The clip is already at the start", assertFailsWith<EditException> { Edits.nudge(sample(), "a", -1) }.message)
        // The last clip can move right; with a 5-frame gap a 10-frame nudge back stops at the neighbour.
        val right = Edits.nudge(sample(), "b", 5)
        assertEquals(4 * sec + FrameRate.FPS_30.timeOfFrame(5), right.findClip("b").second.startUs)
        assertEquals(4 * sec, Edits.nudge(right, "b", -10).findClip("b").second.startUs)
        // Music starts at 5 s on its own track: a big left nudge stops at 0:00.
        assertEquals(0L, Edits.nudge(sample(), "music", -1_000).findClip("music").second.startUs)
    }

    @Test fun nudgeMovesOneFrameAtNtsc() {
        val fr = FrameRate.NTSC_29_97
        var t = Timeline(listOf(Track("a1", TrackKind.AUDIO, listOf(Clip("m", "x", fr.timeOfFrame(1), 0, sec)))), frameRate = fr)
        for (frame in 2L..6L) {
            t = Edits.nudge(t, "m", 1)
            assertEquals(fr.timeOfFrame(frame), t.findClip("m").second.startUs)
        }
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

class MotionEditsTest {
    private val t = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, US_PER_SECOND)))))

    @Test fun setMotionSwapsKenBurnsAndParallax() {
        val kb = KenBurns(ViewRect(), ViewRect(zoom = 1.3f))
        val withKb = Edits.setMotion(t, "a", kb, null)
        assertEquals(kb, withKb.findClip("a").second.kenBurns)
        val withPx = Edits.setMotion(withKb, "a", null, Parallax())
        assertEquals(null, withPx.findClip("a").second.kenBurns)
        assertEquals(Parallax(), withPx.findClip("a").second.parallax)
        assertFailsWith<IllegalArgumentException> { Edits.setMotion(t, "a", kb, Parallax()) }
        assertFailsWith<IllegalArgumentException> { ViewRect(zoom = 0.5f) }
    }
}
