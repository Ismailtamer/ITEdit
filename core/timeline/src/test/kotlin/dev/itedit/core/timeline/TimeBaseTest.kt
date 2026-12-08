package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals

class TimeBaseTest {
    @Test fun ntscFramesRoundTripWithoutDrift() {
        val fr = FrameRate.NTSC_29_97
        // One hour of 29.97 fps: frame index must round-trip exactly at every frame.
        for (frame in listOf(0L, 1L, 1_000L, 107_892L)) {
            assertEquals(frame, fr.frameAt(fr.timeOfFrame(frame)))
        }
    }

    @Test fun sampleConversionIsExactAt48k() {
        val oneHourUs = 3_600L * US_PER_SECOND
        assertEquals(172_800_000L, usToSamples(oneHourUs, 48_000))
        assertEquals(oneHourUs, samplesToUs(172_800_000L, 48_000))
    }
}
