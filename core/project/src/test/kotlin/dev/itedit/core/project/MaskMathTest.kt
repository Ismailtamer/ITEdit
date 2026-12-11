package dev.itedit.core.project

import kotlin.test.assertFailsWith
import dev.itedit.core.timeline.TrackKind
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.MaskOp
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

    @Test fun stackedMasksAddSubtractAndIntersect() {
        val left = Mask(MaskShape.RECT, centerX = 0.25f, width = 0.5f, height = 1f, feather = 0f)
        val right = left.copy(centerX = 0.75f)
        val ring = Mask(MaskShape.CIRCLE, width = 0.2f, height = 0.2f, feather = 0f, op = MaskOp.SUBTRACT)
        val aspect = 1f
        // Add: both halves covered.
        assertEquals(1f, MaskMath.coverage(left, listOf(right.copy(op = MaskOp.ADD)), 0.9f, 0.5f, aspect), 1e-3f)
        // Subtract: hole in the middle of the left half.
        val holed = listOf(ring.copy(centerX = 0.25f))
        assertEquals(0f, MaskMath.coverage(left, holed, 0.25f, 0.5f, aspect), 1e-3f)
        assertEquals(1f, MaskMath.coverage(left, holed, 0.05f, 0.1f, aspect), 1e-3f)
        // Intersect: only where both are.
        assertEquals(0f, MaskMath.coverage(left, listOf(right.copy(op = MaskOp.INTERSECT)), 0.1f, 0.5f, aspect), 1e-3f)
        assertEquals(0.3f, MaskMath.combine(0.5f, 0.6f, MaskOp.INTERSECT), 1e-6f)
    }

    @Test fun expandGrowsTheShape() {
        val c = Mask(MaskShape.CIRCLE, width = 0.2f, height = 0.2f, feather = 0f)
        assertEquals(0f, MaskMath.coverage(c, 0.5f, 0.65f, 1f), 1e-3f)
        assertEquals(1f, MaskMath.coverage(c.copy(expand = 0.1f), 0.5f, 0.65f, 1f), 1e-3f)
    }

    @Test fun extraMasksNeedAFirstAndAreCapped() {
        val tl = Timeline(listOf(Track("v", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 1_000_000)))))
        assertFailsWith<EditException> { Edits.setExtraMasks(tl, "c", listOf(Mask())) }
        val masked = Edits.setMask(tl, "c", Mask())
        assertFailsWith<EditException> { Edits.setExtraMasks(masked, "c", List(Mask.MAX_EXTRA + 1) { Mask() }) }
        val stacked = Edits.setExtraMasks(masked, "c", listOf(Mask(op = MaskOp.SUBTRACT)))
        assertEquals(1, stacked.findClip("c").second.extraMasks.size)
        // Removing the first mask drops the stack too.
        assertTrue(Edits.setMask(stacked, "c", null).findClip("c").second.extraMasks.isEmpty())
    }
}
