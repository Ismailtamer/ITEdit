package dev.itedit.core.project

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongPrepTest {
    private fun tone(hz: Double) = FloatArray(16_000) { sin(2 * PI * hz * it / 16_000).toFloat() * 0.5f }
    private fun rms(x: FloatArray) = kotlin.math.sqrt(x.drop(4_000).sumOf { (it * it).toDouble() } / (x.size - 4_000))

    @Test fun bandPassCutsBassAndKeepsVoice() {
        assertTrue(rms(SongPrep.bandPass(tone(50.0))) < 0.05)
        assertTrue(rms(SongPrep.bandPass(tone(1_000.0))) > 0.3)
    }

    @Test fun voiceBandLevelsToPeak() {
        assertTrue(SongPrep.voiceBand(tone(1_000.0)).maxOf { kotlin.math.abs(it) } in 0.85f..0.95f)
    }

    @Test fun promptSkipsRepeatedLines() {
        assertEquals("يا ليل يا عين نامي", SongPrep.lyricsPrompt("يا ليل\nيا عين\nيا ليل\nنامي"))
        assertNull(SongPrep.lyricsPrompt("  \n"))
    }
}
