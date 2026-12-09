package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScopesTest {
    private fun px(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun histogramAndWaveformCountEveryPixel() {
        // Left half black, right half white.
        val w = 4
        val h = 2
        val pixels = IntArray(w * h) { i -> if (i % w < 2) px(0, 0, 0) else px(255, 255, 255) }
        val s = Scopes.analyze(pixels, w, h, columns = 2, levels = 10)
        assertEquals(4, s.histogram[3][0])
        assertEquals(4, s.histogram[3][255])
        assertEquals(4, s.waveform[0 * 10 + 0], "left column all at black")
        assertEquals(4, s.waveform[1 * 10 + 9], "right column all at white")
    }

    @Test fun vectorscopePutsGreyInTheCentreAndRedUp() {
        val grey = Scopes.analyze(intArrayOf(px(128, 128, 128)), 1, 1, vectorSize = 65)
        assertEquals(1, grey.vectorscope[32 * 65 + 32])
        val red = Scopes.analyze(intArrayOf(px(255, 0, 0)), 1, 1, vectorSize = 65)
        val idx = red.vectorscope.indexOfFirst { it > 0 }
        assertTrue(idx / 65 < 32, "red sits above centre")
    }

    @Test fun gradeShowsInTheScopes() {
        val pixels = IntArray(16) { px(100, 100, 100) }
        val plain = Scopes.analyze(pixels, 4, 4)
        val bright = Scopes.analyze(pixels, 4, 4, grade = ColorGrade.matrix(ColorAdjust(brightness = 0.5f)))
        val mean = { r: Scopes.Result -> r.histogram[3].withIndex().sumOf { (i, c) -> i * c } / 16 }
        assertTrue(mean(bright) > mean(plain))
    }

    @Test fun transferRoundTrips() {
        for (v in listOf(0f, 0.02f, 0.2f, 0.5f, 1f)) assertEquals(v, Scopes.toDisplay(Scopes.toLinear(v)), 1e-4f)
    }
}
