package dev.itedit.core.timeline

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackingTest {
    private fun frame(w: Int, h: Int, bx: Int, by: Int): LumaFrame {
        val px = IntArray(w * h) { i -> 40 + ((i % w) * 7 + (i / w) * 13) % 23 }
        // A distinctive bright blob with a dark ring, 9x9.
        for (y in -4..4) for (x in -4..4) px[(by + y) * w + bx + x] = if (abs(x) == 4 || abs(y) == 4) 10 else 200 + x * 5 + y * 3
        return LumaFrame(w, h, px)
    }

    @Test fun followsMovingBlob() {
        val t = PatchTracker(frame(160, 90, 50, 40), 50f, 40f)
        var last = t.start
        for ((bx, by) in listOf(55 to 42, 61 to 45, 66 to 43, 72 to 40)) {
            last = t.next(frame(160, 90, bx, by))
            assertTrue(!last.lost)
            assertTrue(abs(last.x - bx) < 1.1f && abs(last.y - by) < 1.1f, "at $bx,$by got ${last.x},${last.y}")
        }
    }

    @Test fun reportsLostWhenBlobIsGone() {
        val t = PatchTracker(frame(160, 90, 50, 40), 50f, 40f)
        val blank = LumaFrame(160, 90, IntArray(160 * 90) { 90 })
        assertTrue(t.next(blank).lost)
    }

    @Test fun simplifyKeepsLineEndsOnly() {
        val line = (0..10).map { TrackSample(it * 100_000L, 0.1f + it * 0.05f, 0.5f) }
        assertEquals(2, Tracking.simplify(line).size)
    }

    @Test fun pinWritesKeysRelativeToStart() {
        val clip = Clip("t", "m", 0, 0, 10_000_000, props = ClipProps(x = Animated(0.2f), y = Animated(-0.3f)))
        val tl = Timeline(listOf(Track("o", TrackKind.TEXT, listOf(clip))))
        val s = listOf(TrackSample(0, 0.5f, 0.5f), TrackSample(5_000_000, 0.6f, 0.4f), TrackSample(10_000_000, 0.7f, 0.5f))
        val out = Edits.pinToTrack(tl, "t", s, yDown = true).tracks[0].clips[0]
        assertEquals(0.2f, out.props.x.at(0), 1e-4f)
        assertEquals(0.6f, out.props.x.at(10_000_000), 1e-4f)
        assertEquals(-0.3f, out.props.y.at(0), 1e-4f)
        val up = Edits.pinToTrack(tl, "t", s, yDown = false).tracks[0].clips[0]
        assertEquals(-0.23333f, up.props.y.at(5_000_000), 1e-4f)
    }
}
