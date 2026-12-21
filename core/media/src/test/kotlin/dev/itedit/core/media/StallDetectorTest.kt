package dev.itedit.core.media

import dev.itedit.core.media.StallDetector.Action
import org.junit.Test
import org.junit.Assert.assertEquals

class StallDetectorTest {
    private val duration = 10_000_000L

    @Test
    fun movingClockNeverTriggers() {
        val d = StallDetector()
        for (i in 0..200) assertEquals(Action.None, d.tick(i * 16L, true, i * 16_000L, duration))
    }

    @Test
    fun pausedOrEndedNeverTriggers() {
        val d = StallDetector()
        for (i in 0..200) assertEquals(Action.None, d.tick(i * 16L, false, 2_000_000, duration))
        for (i in 0..200) assertEquals(Action.None, d.tick(i * 16L, true, duration, duration))
    }

    @Test
    fun stuckClockReseeksFurtherEachTimeThenGivesUp() {
        val d = StallDetector(stallAfterMs = 1_000, maxNudges = 2, nudgeStepUs = 100_000)
        assertEquals(Action.None, d.tick(0, true, 3_000_000, duration))
        assertEquals(Action.None, d.tick(999, true, 3_000_000, duration))
        assertEquals(Action.Reseek(3_100_000), d.tick(1_000, true, 3_000_000, duration))
        // Seek landed but the clock is stuck again.
        assertEquals(Action.None, d.tick(1_100, true, 3_100_000, duration))
        assertEquals(Action.Reseek(3_300_000), d.tick(2_100, true, 3_100_000, duration))
        assertEquals(Action.None, d.tick(2_200, true, 3_300_000, duration))
        assertEquals(Action.GiveUp(3_300_000), d.tick(3_200, true, 3_300_000, duration))
    }

    @Test
    fun realProgressResetsTheNudgeBudget() {
        val d = StallDetector(stallAfterMs = 1_000, maxNudges = 1, nudgeStepUs = 100_000)
        d.tick(0, true, 1_000_000, duration)
        assertEquals(Action.Reseek(1_100_000), d.tick(1_000, true, 1_000_000, duration))
        // Plays on normally for a while...
        var t = 1_000L
        var pos = 1_100_000L
        repeat(60) { t += 16; pos += 16_000; d.tick(t, true, pos, duration) }
        // ...then sticks again: it gets a fresh nudge instead of giving up.
        d.tick(t + 16, true, pos, duration)
        assertEquals(Action.Reseek(pos + 100_000), d.tick(t + 1_016, true, pos, duration))
    }

    @Test
    fun slowBufferingGetsLongerGraceThanAFrozenClock() {
        val d = StallDetector(stallAfterMs = 1_000, bufferingStallAfterMs = 8_000)
        d.tick(0, true, 5_000_000, duration, buffering = true)
        assertEquals(Action.None, d.tick(7_000, true, 5_000_000, duration, buffering = true))
        assertEquals(Action.Reseek(5_100_000), d.tick(8_000, true, 5_000_000, duration, buffering = true))
        val f = StallDetector(stallAfterMs = 1_000, bufferingStallAfterMs = 8_000)
        f.tick(0, true, 5_000_000, duration)
        assertEquals(Action.Reseek(5_100_000), f.tick(1_000, true, 5_000_000, duration))
    }
}
