package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceMathTest {
    @Test fun anchorsMatchTheDetectorLayout() {
        assertEquals(FaceMath.ANCHORS, FaceMath.anchors.size)
        assertEquals(0.5f / 16, FaceMath.anchors[0].first)
        assertEquals(0.5f / 8, FaceMath.anchors[512].first)
    }

    @Test fun bestFaceDecodesTheStrongestAnchor() {
        val reg = FloatArray(FaceMath.ANCHORS * 16)
        val scores = FloatArray(FaceMath.ANCHORS) { -20f }
        scores[600] = 4f
        reg[600 * 16 + 2] = 32f // width 0.25
        reg[600 * 16 + 3] = 64f // height 0.5
        val box = assertNotNull(FaceMath.bestFace(reg, scores))
        assertEquals(FaceMath.anchors[600].first, box.cx, 1e-5f)
        assertEquals(0.25f, box.w, 1e-5f)
        assertEquals(0.5f, box.h, 1e-5f)
        assertNull(FaceMath.bestFace(reg, FloatArray(FaceMath.ANCHORS) { -5f }))
    }

    @Test fun cropIsSquareAndOneAndAHalfTimesTheFace() {
        val (cx, cy, side) = FaceMath.cropSquare(FaceMath.Box(0.5f, 0.25f, 0.2f, 0.3f, 1f), 1000, 800)
        assertEquals(500f, cx)
        assertEquals(200f, cy)
        assertEquals(1.5f * 240f, side, 1e-3f)
    }

    @Test fun marksComeOutInFrameHeightsAndInsideTheFrame() {
        val p = FloatArray(FaceMath.POINTS * 2)
        fun set(i: Int, x: Float, y: Float) { p[i * 2] = x; p[i * 2 + 1] = y }
        set(10, 0.5f, 0.1f); set(152, 0.5f, 0.5f); set(234, 0.3f, 0.3f); set(454, 0.7f, 0.3f)
        set(33, 0.38f, 0.25f); set(133, 0.46f, 0.25f); set(362, 0.54f, 0.25f); set(263, 0.62f, 0.25f)
        set(468, 0.42f, 0.25f); set(473, 0.58f, 0.25f)
        set(61, 0.42f, 0.4f); set(291, 0.58f, 0.4f); set(0, 0.5f, 0.38f); set(17, 0.5f, 0.42f); set(13, 0.5f, 0.39f); set(14, 0.5f, 0.41f)
        val m = FaceMath.marks(p, aspect = 1f)
        assertEquals(0.2f, m.halfW, 1e-5f)
        assertEquals(0.2f, m.halfH, 1e-5f)
        assertEquals(0.08f, m.mouthHalfW, 1e-5f)
        assertEquals(0.02f, m.mouthHalfH, 1e-5f)
        assertEquals(0.01f, m.mouthInnerHalfH, 1e-5f)
        assertTrue(m.eyeR in 0.05f..0.09f)
        assertEquals(0.42f, m.sockLx, 1e-5f); assertEquals(0.58f, m.sockRx, 1e-5f); assertEquals(0.25f, m.sockLy, 1e-5f)
        // Same face in a frame twice as wide: x distances double in frame-heights.
        assertEquals(0.4f, FaceMath.marks(p, aspect = 2f).halfW, 1e-5f)
    }
}
