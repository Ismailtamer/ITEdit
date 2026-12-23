package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InpaintingTest {
    @Test fun noMarksNoWindow() = assertNull(Inpainting.window(FloatArray(100 * 80), 100, 80))

    @Test fun windowIsSquareAroundMarksAndInsideThePicture() {
        val w = 200; val h = 100
        val m = FloatArray(w * h)
        for (y in 90..99) for (x in 190..199) m[y * w + x] = 1f
        val (x, y, side) = Inpainting.window(m, w, h)!!.toList()
        assertEquals(64, side)
        assertEquals(136, x)
        assertEquals(36, y)
    }

    @Test fun windowNeverExceedsTheShortSide() {
        val m = FloatArray(300 * 60) { 1f }
        assertEquals(60, Inpainting.window(m, 300, 60)!![2])
    }

    @Test fun packZeroesHolesAndScalesRgb() {
        val n = Inpainting.SIDE * Inpainting.SIDE
        val px = IntArray(n) { 0xFFFFFFFF.toInt() }
        val hole = BooleanArray(n).also { it[0] = true }
        val v = Inpainting.pack(px, hole)
        assertEquals(-0.5f, v[0]); assertEquals(0.5f, v[1])
        assertEquals(0f, v[n]); assertEquals(1f, v[n + 1])
    }

    @Test fun unpackClampsToBytes() {
        val n = Inpainting.SIDE * Inpainting.SIDE
        val out = FloatArray(3 * n).also { it[0] = -2f; it[n] = 0f; it[2 * n] = 2f }
        assertContentEquals(intArrayOf(0xFF008000.toInt() or 0xFF), Inpainting.unpack(out).copyOf(1))
    }
}
