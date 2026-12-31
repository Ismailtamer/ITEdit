package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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

    @Test fun moveShovingPassesNeighboursWithoutOverlap() {
        val base = sample()
        val tl = base.copy(tracks = base.tracks.map { if (it.id != "a1") it else it.copy(clips = listOf(
            Clip("x", "m3", startUs = 0, sourceStartUs = 0, sourceEndUs = 2 * sec),
            Clip("y", "m3", startUs = 2 * sec, sourceStartUs = 0, sourceEndUs = 2 * sec),
            Clip("z", "m3", startUs = 6 * sec, sourceStartUs = 0, sourceEndUs = 2 * sec),
        )) })
        val r = Edits.moveShoving(tl, "z", newStartUs = 1 * sec)
        val c = r.track("a1").sortedClips
        assertEquals(listOf("x", "z", "y"), c.map { it.id })
        assertEquals(listOf(0L, 2 * sec, 4 * sec), c.map { it.startUs })
        val back = Edits.moveShoving(r, "x", newStartUs = 5 * sec).track("a1").sortedClips
        assertEquals(listOf("z", "y", "x"), back.map { it.id })
        assertTrue(back.zipWithNext().all { (p, n) -> p.endUs <= n.startUs })
    }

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

    @Test fun nudgeStopsAtNeighboursAndStart() {
        assertEquals("The clip is already at the start", assertFailsWith<EditException> { Edits.nudge(sample(), "a", -1) }.message)
        // The last clip can move right; with a 5-frame gap a 10-frame nudge back stops at the neighbour.
        val right = Edits.nudge(sample(), "b", 5)
        assertEquals(4 * sec + FrameRate.FPS_30.timeOfFrame(5), right.findClip("b").second.startUs)
        assertEquals(4 * sec, Edits.nudge(right, "b", -10).findClip("b").second.startUs)
        // Music starts at 5 s on its own track: a big left nudge stops at 0:00.
        assertEquals(0L, Edits.nudge(sample(), "music", -1_000).findClip("music").second.startUs)
    }

    private fun mainTrack() = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(
                Clip("a", "m1", startUs = 0, sourceStartUs = 0, sourceEndUs = 4 * sec),
                Clip("b", "m2", startUs = 4 * sec, sourceStartUs = sec, sourceEndUs = 4 * sec),
                Clip("c", "m3", startUs = 7 * sec, sourceStartUs = 2 * sec, sourceEndUs = 5 * sec),
            )),
            Track("a1", TrackKind.AUDIO, listOf(Clip("music", "m4", startUs = 0, sourceStartUs = 0, sourceEndUs = 10 * sec))),
        ),
        frameRate = FrameRate.FPS_30,
    )

    @Test fun nudgeOnTouchingMainTrackClipsSlides() {
        val f = FrameRate.FPS_30.timeOfFrame(1)
        // Right: b moves a frame, a fills the space with one more frame, c loses its first frame. Length unchanged.
        val r = Edits.nudge(mainTrack(), "b", 1)
        assertEquals(4 * sec + f, r.findClip("b").second.startUs)
        assertEquals(sec, r.findClip("b").second.sourceStartUs)
        assertEquals(4 * sec + f, r.findClip("a").second.sourceEndUs)
        assertEquals(7 * sec + f, r.findClip("c").second.startUs)
        assertEquals(2 * sec + f, r.findClip("c").second.sourceStartUs)
        assertEquals(mainTrack().durationUs, r.durationUs)
        assertEquals(0L, r.findClip("music").second.startUs)
        // Left: a loses its last frame, c shows one earlier frame.
        val l = Edits.nudge(mainTrack(), "b", -1)
        assertEquals(4 * sec - f, l.findClip("b").second.startUs)
        assertEquals(4 * sec - f, l.findClip("a").second.sourceEndUs)
        assertEquals(7 * sec - f, l.findClip("c").second.startUs)
        assertEquals(2 * sec - f, l.findClip("c").second.sourceStartUs)
        // The last clip has nothing after it to fill the space, so a left slide would shorten the project.
        assertEquals("The last clip can't slide left: nothing after it would fill the space",
            assertFailsWith<EditException> { Edits.nudge(mainTrack(), "c", -1) }.message)
        // Lanes keep the old rule: touching with a gap behind is refused, never trims the neighbour.
        val lane = Timeline(listOf(Track("o1", TrackKind.OVERLAY, listOf(
            Clip("x", "m1", startUs = 0, sourceStartUs = 0, sourceEndUs = sec),
            Clip("y", "m2", startUs = sec, sourceStartUs = 0, sourceEndUs = sec),
            Clip("z", "m3", startUs = 3 * sec, sourceStartUs = 0, sourceEndUs = sec),
        ))))
        assertEquals("No room: the clip touches the one before it", assertFailsWith<EditException> { Edits.nudge(lane, "y", -1) }.message)
    }

    @Test fun mainTrackSlideNeedsFootageAndExplainsWhenNoneFits() {
        // a's media is exactly 4 s long, so it can't fill a slide to the right.
        assertEquals(
            "No room: the clip before has no more footage to fill the space",
            assertFailsWith<EditException> { Edits.nudge(mainTrack(), "b", 1) { if (it == "m1") 4 * sec else Long.MAX_VALUE } }.message,
        )
        // a is 120 frames long: a 200-frame right slide of b stops while a's neighbour c keeps a frame (c is 90).
        val far = Edits.nudge(mainTrack(), "b", 200)
        assertTrue(far.findClip("c").second.durationUs > 0)
        assertEquals(mainTrack().durationUs, far.durationUs)
        assertEquals("The first clip can't slide right: nothing before it would fill the space",
            assertFailsWith<EditException> { Edits.nudge(mainTrack(), "a", 1) }.message)
        // c's footage starts at 2 s, so b can slide left by at most 60 frames.
        assertEquals(4 * sec - 2 * sec, Edits.nudge(mainTrack(), "b", -200).findClip("b").second.startUs)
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
        val sz = Edits.setMotion(withPx, "a", null, null, SubjectZoom("m"))
        assertEquals(null, sz.findClip("a").second.parallax)
        assertEquals(SubjectZoom("m"), sz.findClip("a").second.subjectZoom)
        assertFailsWith<IllegalArgumentException> { Edits.setMotion(t, "a", null, Parallax(), SubjectZoom("m")) }
        assertFailsWith<IllegalArgumentException> { ViewRect(zoom = 0.5f) }
    }

    @Test fun cutoutIsSetClearedAndRefusedOnAudio() {
        val withCutout = Edits.setCutout(t, "a", Cutout("m"))
        assertEquals("m", withCutout.findClip("a").second.cutout?.matteId)
        assertEquals(null, Edits.setCutout(withCutout, "a", null).findClip("a").second.cutout)
        val audio = Timeline(listOf(Track("a1", TrackKind.AUDIO, listOf(Clip("music", "m", 0, 0, US_PER_SECOND)))))
        assertFailsWith<EditException> { Edits.setCutout(audio, "music", Cutout("m")) }
    }
}
