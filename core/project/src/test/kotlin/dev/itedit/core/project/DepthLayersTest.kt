package dev.itedit.core.project

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DepthLayersTest {
    private val w = 40
    private val h = 30

    /** A near square (nearness 0.9) in the middle of a far wall (0.1). */
    private fun scene(): Pair<IntArray, FloatArray> {
        val inSquare = { i: Int -> i % w in 12 until 28 && i / w in 8 until 22 }
        val argb = IntArray(w * h) { if (inSquare(it)) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val near = FloatArray(w * h) { if (inSquare(it)) 0.9f else 0.1f }
        return argb to near
    }

    @Test fun nearnessIsNormalizedAndBottomIsNear() {
        // Raw values grow toward the top, like a depth (far = large) map with sky at the top.
        val raw = FloatArray(w * h) { (h - it / w).toFloat() * 10 }
        val n = DepthLayers.nearness(raw, w, h, flip = false)
        assertTrue(n.all { it in 0f..1f })
        assertTrue(n[(h - 1) * w] > n[0])
        val flipped = DepthLayers.nearness(raw, w, h, flip = true)
        assertTrue(flipped[(h - 1) * w] < flipped[0])
    }

    @Test fun centersFindTheTwoDepths() {
        val (_, near) = scene()
        val c = DepthLayers.centers(near, 2)
        assertTrue(abs(c[0] - 0.1f) < 0.02f && abs(c[1] - 0.9f) < 0.02f, c.toList().toString())
        assertEquals(0.5f, DepthLayers.thresholds(c)[0], 0.02f)
    }

    @Test fun layersSplitForegroundAndFillTheBackground() {
        val (argb, near) = scene()
        val (back, front) = DepthLayers.build(argb, near, w, h, 2)
        assertTrue(back.depth < front.depth)
        val center = 15 * w + 20
        val corner = 0
        // Background is opaque everywhere, and behind the square it is filled with the wall's blue, not red.
        assertTrue(back.argb.all { it ushr 24 == 255 })
        assertEquals(0x0000FF, back.argb[center] and 0xFFFFFF)
        // Front keeps the square and is see-through over the wall.
        assertEquals(255, front.argb[center] ushr 24)
        assertEquals(0xFF0000, front.argb[center] and 0xFFFFFF)
        assertEquals(0, front.argb[corner] ushr 24)
    }

    @Test fun fillBlendsKnownNeighbors() {
        val argb = IntArray(9) { 0xFF808080.toInt() }
        argb[4] = 0xFFFF00FF.toInt()
        val known = BooleanArray(9) { it != 4 }
        val out = DepthLayers.fill(argb, known, 3, 3)
        assertEquals(0x808080, out[4] and 0xFFFFFF)
    }

    @Test fun dilateGrowsBySquareRadius() {
        val m = BooleanArray(25).also { it[12] = true }
        val d = DepthLayers.dilate(m, 5, 5, 1)
        assertEquals(9, d.count { it })
        assertTrue(d[6] && d[18] && !d[0])
    }

    @Test fun resampleKeepsConstantsAndCorners() {
        val src = floatArrayOf(0f, 1f, 0f, 1f)
        val out = DepthLayers.resample(src, 2, 2, 4, 4)
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(1f, out[3], 1e-6f)
    }
}
