package dev.itedit.core.timeline

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeedTest {
    private val sec = US_PER_SECOND

    private fun timeline(vararg clips: Clip, ripple: Boolean = true) = Timeline(
        tracks = listOf(Track("v1", TrackKind.VIDEO, clips.toList())),
        rippleEnabled = ripple,
    )

    @Test fun constantSpeedScalesDuration() {
        val c = Clip("a", "m", 0, 0, 4 * sec, speed = Speed(2f))
        assertEquals(2 * sec, c.durationUs)
        assertEquals(2 * sec, c.sourceAt(sec))
        assertEquals(sec, c.timelineAt(2 * sec))
        assertEquals(8 * sec, Clip("b", "m", 0, 0, 4 * sec, speed = Speed(0.5f)).durationUs)
    }

    private fun ramp(r: SpeedRamp, start: Long, end: Long, f: Float = 1f) = Speed(f, r, start, end)

    @Test fun rampDurationIsIntegralOfInverseSpeed() {
        val dur = 6_400_000L
        val s = ramp(SpeedRamp.FLASH_IN, 0, dur)
        var expected = 0.0
        for (i in 0 until Speed.STEPS) expected += dur.toDouble() / Speed.STEPS / s.step(i)
        val c = Clip("a", "m", 0, 0, dur, speed = s)
        assertEquals(Math.round(expected), c.durationUs)
        assertTrue(c.durationUs < dur) // flash in is faster than 1x at the start
        assertEquals(s.step(0), s.speedAt(0))
        assertEquals(s.step(1), s.speedAt(100_000))
        assertEquals(100_000L, s.nextChangeUs(0))
        assertEquals(null, s.nextChangeUs(dur))
    }

    @Test fun integralAndInverseAgree() {
        val s = ramp(SpeedRamp.MONTAGE, sec, 11 * sec, 1.5f)
        for (src in listOf(0L, sec + 123_456L, 4 * sec, 7_777_777L, 11 * sec, 13 * sec)) {
            val back = s.inverse(s.integral(src))
            assertTrue(abs(back - src) < 1.0, "src=$src back=$back")
        }
    }

    @Test fun splitKeepsTotalLengthExactly() {
        val clip = Clip("a", "m", sec, 0, 8 * sec, speed = ramp(SpeedRamp.HERO, 0, 8 * sec))
        val later = Clip("z", "m", clip.endUs, 0, sec)
        val t1 = Edits.split(timeline(clip, later), "a", 3 * sec, "b")
        val (l, r, z) = t1.tracks[0].clips
        assertEquals(l.endUs, r.startUs)
        assertEquals(l.sourceEndUs, r.sourceStartUs)
        assertEquals(clip.endUs, r.endUs)
        assertEquals(later.startUs, z.startUs)
        assertTrue(abs(l.endUs - 3 * sec) <= 10)
        assertEquals(clip.speed, r.speed) // ramp anchored in source time, unchanged by split
    }

    @Test fun slowConstantSplitIsAdditive() {
        val clip = Clip("a", "m", 0, 0, 3 * sec, speed = Speed(0.3f))
        val t = Edits.split(timeline(clip), "a", 1_000_001, "b")
        val (l, r) = t.tracks[0].clips
        assertEquals(l.endUs, r.startUs)
        assertEquals(clip.endUs, r.endUs)
    }

    @Test fun trimsConvertTimelineDeltaThroughSpeed() {
        val a = Clip("a", "m", 0, 0, 4 * sec, speed = Speed(2f))
        val b = Clip("b", "m", 2 * sec, 0, 2 * sec)
        val t = Edits.trimEnd(timeline(a, b), "a", -sec)
        val (a2, b2) = t.tracks[0].clips
        assertEquals(2 * sec, a2.sourceDurationUs)
        assertEquals(sec, a2.durationUs)
        assertEquals(sec, b2.startUs)
        val h = Edits.trimStart(timeline(a, b, ripple = false), "a", sec).tracks[0].clips[0]
        assertEquals(2 * sec, h.sourceStartUs)
        assertEquals(sec, h.startUs)
        assertEquals(2 * sec, h.endUs)
    }

    @Test fun setSpeedRipplesFollowingClips() {
        val a = Clip("a", "m", 0, 0, 4 * sec)
        val b = Clip("b", "m", 4 * sec, 0, 2 * sec)
        val t = Edits.setSpeed(timeline(a, b), "a", Speed(4f))
        assertEquals(sec, t.tracks[0].clips[1].startUs)
        val slow = Edits.setSpeed(timeline(a, b), "a", Speed(0.5f))
        assertEquals(8 * sec, slow.tracks[0].clips[1].startUs)
    }

    @Test fun setSpeedKeepsClipEndOnFrameGrid() {
        val t = Edits.setSpeed(timeline(Clip("a", "m", 0, 0, sec)), "a", Speed(3f))
        val c = t.tracks[0].clips[0]
        // 1 s at 3x is exactly 10 frames at 30 fps (frame 10 starts at 333333 µs, rounded down).
        assertEquals(t.frameRate.timeOfFrame(10), c.endUs)
        assertTrue(c.sourceEndUs <= sec)
        val ramped = Edits.setSpeed(timeline(Clip("b", "m", 0, 0, 5 * sec)), "b", Speed(1f, SpeedRamp.BULLET))
        val r = ramped.tracks[0].clips[0]
        val f = ramped.frameRate
        assertTrue(abs(r.endUs - f.snap(r.endUs + 5)) <= 5, "end ${r.endUs}")
        assertEquals(0L, r.speed.rampStartUs)
        assertEquals(5 * sec, r.speed.rampEndUs)
    }
}
