package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceoverTest {
    @Test fun silenceIsFloor() {
        assertEquals(Voiceover.FLOOR_DB, Voiceover.peakDb(0))
        assertEquals(0f, Voiceover.meterFill(0))
    }

    @Test fun fullScaleIsZeroDb() {
        assertEquals(0f, Voiceover.peakDb(32767), 1e-4f)
        assertEquals(1f, Voiceover.meterFill(40000), 1e-4f)
    }

    @Test fun halfScaleIsAboutMinusSix() {
        assertEquals(-6.02f, Voiceover.peakDb(16384), 0.05f)
        assertEquals(0.9f, Voiceover.meterFill(16384), 0.01f)
    }
}
