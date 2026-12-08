package dev.itedit.core.subtitle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SrtCodecTest {
    private val sample = "﻿1\r\n00:00:01,000 --> 00:00:02,500\r\nHello\r\nworld\r\n\r\n2\r\n00:00:03.2 --> 00:00:04,000\r\nSecond\r\n"

    @Test fun parsesLenientInput() {
        val cues = SrtCodec.parse(sample)
        assertEquals(2, cues.size)
        assertEquals(SubtitleCue(1_000_000, 2_500_000, "Hello\nworld"), cues[0])
        assertEquals(3_200_000, cues[1].startUs)
    }

    @Test fun roundTripIsStable() {
        val once = SrtCodec.serialize(SrtCodec.parse(sample))
        assertEquals(once, SrtCodec.serialize(SrtCodec.parse(once)))
        assertTrue(once.startsWith("1\n00:00:01,000 --> 00:00:02,500\nHello\nworld\n"))
    }

    @Test fun vttRoundTrip() {
        val cues = SrtCodec.parse(sample)
        assertEquals(cues, VttCodec.parse(VttCodec.serialize(cues)))
    }

    @Test fun validatorRejectsTimingChanges() {
        val original = SrtCodec.parse(sample)
        val shifted = original.mapIndexed { i, c -> if (i == 1) c.copy(startUs = c.startUs + 1_000) else c.copy(text = "x") }
        val problems = SubtitleValidator.validateTextOnlyEdit(original, shifted)
        assertEquals(listOf<SubtitleValidator.Problem>(SubtitleValidator.Problem.TimingChanged(1)), problems)
    }
}
