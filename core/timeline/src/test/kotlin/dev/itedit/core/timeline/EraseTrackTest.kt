package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals

class EraseTrackTest {
    private val erase = Erase(
        areas = listOf(EraseArea(0.1f, 0.1f, 0.2f, 0.1f)),
        track = listOf(EraseKey(1_000_000, 0f, 0f), EraseKey(3_000_000, 0.2f, -0.1f)),
        trackOriginUs = 1_000_000,
    )

    @Test fun noTrackMeansNoDrift() = assertEquals(0f to 0f, Erase().offsetAt(5))

    @Test fun holdsOutsideAndInterpolatesInside() {
        assertEquals(0f to 0f, erase.offsetAt(0))
        assertEquals(0.1f to -0.05f, erase.offsetAt(2_000_000))
        assertEquals(0.2f to -0.1f, erase.offsetAt(9_000_000))
    }
}
