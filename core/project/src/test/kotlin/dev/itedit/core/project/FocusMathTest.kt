package dev.itedit.core.project

import dev.itedit.core.timeline.Focus
import dev.itedit.core.timeline.FocusKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FocusMathTest {
    private val base = Focus("d", depth = 0.7f)

    @Test fun noKeysUsesFixedDepth() = assertEquals(0.7f, FocusMath.depthAt(base, 5_000_000))

    @Test fun pullEasesBetweenKeysAndHoldsOutside() {
        val f = base.copy(keys = listOf(FocusKey(1_000_000, 0.9f), FocusKey(3_000_000, 0.1f)))
        assertEquals(0.9f, FocusMath.depthAt(f, 0))
        assertEquals(0.5f, FocusMath.depthAt(f, 2_000_000), 1e-4f)
        assertEquals(0.1f, FocusMath.depthAt(f, 9_000_000))
    }

    @Test fun blurIsZeroInsideRangeAndGrowsWithDistance() {
        assertEquals(0f, FocusMath.blur(0.75f, 0.7f, 0.1f, 1f))
        assertTrue(FocusMath.blur(0.1f, 0.7f, 0.1f, 1f) > FocusMath.blur(0.4f, 0.7f, 0.1f, 1f))
        assertEquals(0f, FocusMath.blur(0.1f, 0.7f, 0.1f, 0f))
    }

    @Test fun withKeyReplacesNearbyKey() {
        val f = FocusMath.withKey(FocusMath.withKey(base, 1_000_000, 0.2f), 1_100_000, 0.8f)
        assertEquals(listOf(FocusKey(1_100_000, 0.8f)), f.keys)
    }

    @Test fun sampleStepIsCapped() = assertEquals(2_000_000L, FocusMath.stepUs(300_000_000))
}
