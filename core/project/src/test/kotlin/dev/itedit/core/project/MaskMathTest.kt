package dev.itedit.core.project

import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.MaskShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MaskMathTest {
    private fun cov(m: Mask, u: Float, v: Float) = MaskMath.coverage(m, u, v, 16f / 9f)

    @Test
    fun everyShapeKeepsItsCenterAndDropsFarCorners() {
        for (shape in MaskShape.entries.filter { it != MaskShape.LINEAR }) {
            val m = Mask(shape, feather = 0f, width = 0.4f, height = 0.4f)
            assertEquals(1f, cov(m, 0.5f, 0.52f), 1e-3f, "$shape center")
            assertEquals(0f, cov(m, 0.02f, 0.02f), 1e-3f, "$shape corner")
        }
    }

    @Test
    fun circleIsRoundOnWideFrames() {
        val m = Mask(MaskShape.CIRCLE, width = 0.5f, height = 0.5f, feather = 0f)
        // Radius 0.25 frame heights: in x that is 0.25 / aspect of the width.
        val edgeU = 0.5f + 0.25f / (16f / 9f)
        assertEquals(1f, cov(m, edgeU - 0.01f, 0.5f), 1e-3f)
        assertEquals(0f, cov(m, edgeU + 0.01f, 0.5f), 1e-3f)
    }

    @Test
    fun featherIsHalfAtTheEdgeAndInvertFlips() {
        val m = Mask(MaskShape.LINEAR, feather = 0.4f)
        assertEquals(0.5f, cov(m, 0.3f, 0.5f), 0.01f)
        assertTrue(cov(m, 0.3f, 0.2f) > 0.99f)
        assertTrue(cov(m, 0.3f, 0.8f) < 0.01f)
        assertEquals(1f - cov(m, 0.3f, 0.45f), cov(m.copy(invert = true), 0.3f, 0.45f), 1e-5f)
    }

    @Test
    fun rotationTurnsTheLinearMask() {
        val m = Mask(MaskShape.LINEAR, feather = 0f, rotation = 90f)
        // After a quarter turn the kept side is one of the frame's halves left/right, not top/bottom.
        assertTrue(cov(m, 0.1f, 0.5f) != cov(m, 0.9f, 0.5f))
        assertEquals(cov(m, 0.1f, 0.1f), cov(m, 0.1f, 0.9f), 1e-3f)
    }

    @Test
    fun mirrorKeepsABand() {
        val m = Mask(MaskShape.MIRROR, height = 0.2f, feather = 0f)
        assertEquals(1f, cov(m, 0.1f, 0.5f), 1e-3f)
        assertEquals(0f, cov(m, 0.1f, 0.7f), 1e-3f)
    }
}
