package dev.itedit.core.project

import dev.itedit.core.timeline.Cutout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CutoutMathTest {
    private val c = Cutout("m")

    @Test fun subjectStaysAndBackgroundGoes() {
        assertEquals(1f, CutoutMath.alpha(0.95f, c))
        assertEquals(0f, CutoutMath.alpha(0.05f, c))
        assertEquals(0.5f, CutoutMath.alpha(0.5f, c), 0.01f)
    }

    @Test fun growKeepsMoreAndShrinkKeepsLess() {
        val mid = 0.4f
        assertTrue(CutoutMath.alpha(mid, c.copy(grow = 0.5f)) > CutoutMath.alpha(mid, c))
        assertTrue(CutoutMath.alpha(mid, c.copy(grow = -0.5f)) < CutoutMath.alpha(mid, c))
    }

    @Test fun invertKeepsTheBackground() {
        assertEquals(0f, CutoutMath.alpha(0.95f, c.copy(invert = true)))
        assertEquals(1f, CutoutMath.alpha(0.05f, c.copy(invert = true)))
    }

    @Test fun softnessWidensTheEdge() {
        val p = 0.62f
        assertTrue(CutoutMath.alpha(p, c.copy(softness = 0f)) > CutoutMath.alpha(p, c.copy(softness = 1f)))
    }

    @Test fun frameLookupClampsAndInterpolates() {
        assertEquals(CutoutMath.At(0, 0f), CutoutMath.frameAt(-5, 1_000_000, 125_000, 10))
        assertEquals(CutoutMath.At(9, 0f), CutoutMath.frameAt(99_000_000, 1_000_000, 125_000, 10))
        val at = CutoutMath.frameAt(1_187_500, 1_000_000, 125_000, 10)
        assertEquals(1, at.index)
        assertEquals(0.5f, at.frac, 0.001f)
        assertEquals(CutoutMath.At(0, 0f), CutoutMath.frameAt(5, 0, 125_000, 1))
    }

    @Test fun sampleStepIsCapped() {
        assertEquals(125_000L, CutoutMath.stepUs(10_000_000))
        assertEquals(300_000L, CutoutMath.stepUs(120_000_000))
        assertEquals(81, CutoutMath.sampleCount(10_000_000, 125_000))
    }
}
