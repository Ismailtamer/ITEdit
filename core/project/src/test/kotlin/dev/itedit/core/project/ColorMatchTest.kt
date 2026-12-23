package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorMatchTest {
    private fun solid(r: Int, g: Int, b: Int, n: Int = 100) = IntArray(n) { (0xFF shl 24) or (r shl 16) or (g shl 8) or b }
    private fun ramp() = IntArray(256) { (0xFF shl 24) or (it shl 16) or (it shl 8) or it }

    @Test fun identicalFramesGiveNearIdentity() {
        val h = ColorMatch.histograms(ramp())
        val c = ColorMatch.curves(h, h)
        for (i in listOf(32, 128, 224)) assertTrue(kotlin.math.abs(c[0][i] - i / 255f) < 0.03f, "level $i -> ${c[0][i]}")
    }

    @Test fun darkFrameIsLiftedTowardBrightReference() {
        val dark = ColorMatch.histograms(IntArray(256) { (0xFF shl 24) or ((it / 2) shl 16) or ((it / 2) shl 8) or (it / 2) })
        val c = ColorMatch.curves(dark, ColorMatch.histograms(ramp()))
        assertTrue(c[1][64] > 64 / 255f + 0.1f)
    }

    @Test fun curvesAreMonotone() {
        val c = ColorMatch.curves(ColorMatch.histograms(solid(40, 90, 200)), ColorMatch.histograms(ramp()))
        for (ch in 0..2) for (i in 1 until 256) assertTrue(c[ch][i] >= c[ch][i - 1])
    }

    @Test fun cubeParsesAndStrengthZeroIsIdentity() {
        val c = ColorMatch.curves(ColorMatch.histograms(solid(10, 10, 10)), ColorMatch.histograms(ramp()))
        val lut = CubeLut.parse(ColorMatch.toCube(c, strength = 0f, size = 5))
        assertEquals(5, lut.size)
        val mid = lut.at(2, 3, 4)
        assertEquals(0.5f, mid[0], 1e-5f); assertEquals(0.75f, mid[1], 1e-5f); assertEquals(1f, mid[2], 1e-5f)
    }
}
