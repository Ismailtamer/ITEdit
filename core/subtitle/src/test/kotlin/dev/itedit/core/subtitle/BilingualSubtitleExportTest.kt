package dev.itedit.core.subtitle

import kotlin.test.Test
import kotlin.test.assertTrue

class BilingualSubtitleExportTest {

    @Test fun bilingualSrtStacksSecondaryAbovePrimaryAndKeepsUnmatched() {
        val pri = listOf(SubtitleCue(0, 2_000_000, "Hello world"))
        val sec = listOf(
            SubtitleCue(0, 2_000_000, "مرحبا بالعالم"),
            SubtitleCue(3_000_000, 4_000_000, "شكرا"),
        )
        val out = SubtitleFormats.serializeBilingualSrt(pri, sec)
        assertTrue(out.contains("مرحبا بالعالم\nHello world"))
        assertTrue(out.contains("شكرا"))
    }

    @Test fun bilingualAssEmitsSeparatePrimaryAndSecondaryStyles() {
        val pri = listOf(SubtitleCue(0, 2_500_000, "Line 1"))
        val sec = listOf(SubtitleCue(0, 2_500_000, "السطر الأول"))
        val out = SubtitleFormats.serializeBilingualAss(pri, sec)
        assertTrue(out.contains("Style: Primary,"))
        assertTrue(out.contains("Style: Secondary,"))
        assertTrue(out.contains("Dialogue: 0,0:00:00.00,0:00:02.50,Primary,,0,0,0,,Line 1"))
        assertTrue(out.contains("Dialogue: 1,0:00:00.00,0:00:02.50,Secondary,,0,0,0,,السطر الأول"))
    }
}
