package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CleanPlateTest {
    private fun px(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun movingObjectDropsOut() {
        val bg = px(10, 200, 30)
        val obj = px(250, 0, 0)
        // 5 frames, 4 pixels; the object sits on a different pixel in each of the first 4 frames.
        val frames = List(5) { f -> IntArray(4) { i -> if (f < 4 && i == f) obj else bg } }
        assertTrue(CleanPlate.median(frames).all { it == bg })
    }

    @Test fun evenCountAveragesTheMiddle() {
        val m = CleanPlate.median(listOf(intArrayOf(px(0, 0, 0)), intArrayOf(px(100, 50, 20))))
        assertEquals(px(50, 25, 10), m[0])
    }

    @Test fun sampleTimesAreInsideAndEven() {
        val t = CleanPlate.sampleTimes(0, 9_000_000, 9)
        assertEquals(9, t.size)
        assertEquals(500_000, t.first()); assertEquals(8_500_000, t.last())
        assertTrue(t.zipWithNext().all { (a, b) -> b - a == 1_000_000L })
    }
}
