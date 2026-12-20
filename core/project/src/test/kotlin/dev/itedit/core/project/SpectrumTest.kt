package dev.itedit.core.project

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SpectrumTest {
    private fun tone(hz: Double, seconds: Int, rate: Int = 44_100) =
        ShortArray(rate * seconds) { (sin(2 * PI * hz * it / rate) * 12_000).toInt().toShort() }

    private fun analyze(pcm: ShortArray, channels: Int = 1) =
        SpectrumAnalyzer(44_100, channels).also { it.add(pcm, pcm.size) }.finish()

    @Test fun aToneLightsTheBandNearItsPitch() {
        val track = analyze(tone(1000.0, 2))
        assertTrue(track.frames in 55..62)
        val lv = track.levels(1_000_000, SpectrumAnalyzer.BANDS, 1f, 0f)
        val peak = lv.indices.maxByOrNull { lv[it] }!!
        // 1 kHz sits between 40 Hz and 14 kHz at (ln 25 / ln 350) of the log axis.
        val expected = (Math.log(1000.0 / 40.0) / Math.log(14_000.0 / 40.0) * SpectrumAnalyzer.BANDS).toInt()
        assertTrue(kotlin.math.abs(peak - expected) <= 2, "peak band $peak, expected about $expected")
        assertTrue(lv[peak] > lv[2] + 0.2f && lv[peak] > lv[60] + 0.2f)
    }

    @Test fun silenceIsFlatAndSensitivityScales() {
        val quiet = analyze(ShortArray(44_100))
        assertTrue(quiet.levels(500_000, 16, 3f, 0f).all { it == 0f })
        val track = analyze(tone(440.0, 1))
        val soft = track.levels(500_000, 16, 0.5f, 0f).max()
        val loud = track.levels(500_000, 16, 1f, 0f).max()
        assertTrue(loud >= soft && loud > 0f)
    }

    @Test fun stereoIsMixedAndOutOfRangeTimesAreQuiet() {
        val mono = tone(2000.0, 1)
        val stereo = ShortArray(mono.size * 2) { mono[it / 2] }
        val a = analyze(mono).levels(500_000, 16, 1f, 0f)
        val b = analyze(stereo, channels = 2).levels(500_000, 16, 1f, 0f)
        assertEquals(a.toList(), b.toList())
        val track = analyze(mono)
        assertTrue(track.levels(60_000_000, 16, 1f, 0.5f).all { it == 0f })
        assertTrue(track.levels(-5, 16, 1f, 0.5f).all { it == 0f })
    }

    @Test fun encodeRoundTripsAndSmoothingEasesAStep() {
        val track = analyze(tone(800.0, 1) + ShortArray(44_100))
        val back = assertNotNull(SpectrumTrack.decode(track.encode()))
        assertEquals(track.frames, back.frames)
        // Just after the tone stops the smoothed level is still up, the twitchy one is already down.
        val t = 1_200_000L
        assertTrue(back.levels(t, 16, 1f, 1f).max() > back.levels(t, 16, 1f, 0f).max())
        assertEquals(null, SpectrumTrack.decode(byteArrayOf(1, 2, 3, 4, 5)))
    }

    @Test fun fftOfAnImpulseIsFlat() {
        val re = FloatArray(16).also { it[0] = 1f }
        val im = FloatArray(16)
        SpectrumAnalyzer.fft(re, im)
        assertTrue(re.all { kotlin.math.abs(it - 1f) < 1e-5f } && im.all { kotlin.math.abs(it) < 1e-5f })
    }
}
