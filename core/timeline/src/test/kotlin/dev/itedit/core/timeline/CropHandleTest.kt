package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CropHandleTest {
    private val eps = 1e-5f

    @Test fun edgesMoveOnlyTheirSideAndStopAtMinimumKeep() {
        val c = Crop().dragged(CropHandle.LEFT, 0.2f, 0.5f)
        assertEquals(Crop(left = 0.2f), c)
        val tight = Crop(right = 0.5f).dragged(CropHandle.LEFT, 0.9f, 0f)
        assertEquals(1f - Crop.MIN_KEEP - 0.5f, tight.left, eps)
        assertEquals(0.5f, tight.right)
        assertEquals(0f, Crop(left = 0.1f).dragged(CropHandle.LEFT, -0.5f, 0f).left)
    }

    @Test fun cornersMoveTwoSides() {
        val c = Crop().dragged(CropHandle.BOTTOM_RIGHT, -0.25f, -0.1f)
        assertEquals(0.25f, c.right, eps)
        assertEquals(0.1f, c.bottom, eps)
        assertEquals(0f, c.left)
        assertEquals(0f, c.top)
    }

    @Test fun moveSlidesWithoutResizingAndStaysInFrame() {
        val c = Crop(0.1f, 0.1f, 0.3f, 0.3f).dragged(CropHandle.MOVE, 0.5f, -0.5f)
        assertEquals(0.4f, c.left, eps)
        assertEquals(0f, c.right, eps)
        assertEquals(0f, c.top, eps)
        assertEquals(0.4f, c.bottom, eps)
    }

    @Test fun hitTestFindsCornersEdgesAndInside() {
        val c = Crop(0.2f, 0.2f, 0.2f, 0.2f)
        assertEquals(CropHandle.TOP_LEFT, CropHandle.at(c, 0.21f, 0.19f, 0.04f))
        assertEquals(CropHandle.RIGHT, CropHandle.at(c, 0.8f, 0.5f, 0.04f))
        assertEquals(CropHandle.MOVE, CropHandle.at(c, 0.5f, 0.5f, 0.04f))
        assertNull(CropHandle.at(c, 0.05f, 0.5f, 0.04f))
    }
}
