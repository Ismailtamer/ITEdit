package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExportSettingsTest {
    @Test fun sizesAreEvenAndFollowAspect() {
        assertEquals(1920 to 1080, ExportSettings(shortSide = 1080).size)
        assertEquals(1080 to 1920, ExportSettings(aspect = AspectRatio.PORTRAIT_9_16).size)
        assertEquals(1080 to 1350, ExportSettings(aspect = AspectRatio.PORTRAIT_4_5).size)
        assertEquals(2538 to 1080, ExportSettings(aspect = AspectRatio.CINEMA_235).size)
        assertEquals(3840 to 2160, ExportSettings(shortSide = 2160).size)
    }

    @Test fun originalKeepsTheSourceShape() {
        val portrait = ExportSettings(aspect = AspectRatio.ORIGINAL, originalW = 1080, originalH = 1920)
        assertEquals(1080 to 1920, portrait.size)
        assertEquals(1080f / 1920, portrait.frameAspect)
        assertEquals(16f / 9, ExportSettings(aspect = AspectRatio.ORIGINAL).frameAspect)
    }

    @Test fun fallbackStepsDownAndStopsAt720() {
        assertEquals(720, ExportSettings(shortSide = 1080).fallback()?.shortSide)
        assertNull(ExportSettings(shortSide = 720).fallback())
    }

    @Test fun estimateIsBitrateTimesDuration() {
        val s = ExportSettings(bitrateBps = 8_000_000)
        assertEquals((8_000_000L + 192_000) * 10 / 8, s.estimatedBytes(10_000_000))
    }
}
