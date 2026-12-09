package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WaveformTest {
    @Test fun accumulatesStereoPeaksPerBucket() {
        // 1 s of 48 kHz stereo: silence for the first half, full scale in the right channel for the second.
        val acc = PeakAccumulator(sampleRate = 48_000, channels = 2)
        val half = ShortArray(48_000) // 24k frames x 2 channels
        acc.add(half)
        val loud = ShortArray(48_000) { if (it % 2 == 1) Short.MIN_VALUE else 0 }
        acc.add(loud, loud.size)
        val wf = acc.finish()
        assertEquals(100, wf.peaks.size)
        assertEquals(0f, wf.peak(0, 500_000))
        assertEquals(1f, wf.peak(500_000, 1_000_000))
    }

    @Test fun encodeRoundTripAndRejectsGarbage() {
        val wf = Waveform(100, byteArrayOf(0, 10, -1))
        val back = Waveform.decode(wf.encode())!!
        assertContentEquals(wf.peaks, back.peaks)
        assertNull(Waveform.decode(byteArrayOf(1, 2, 3)))
        assertNull(Waveform.decode(wf.encode().copyOf(18)))
    }

    @Test fun peakOutsideDataIsZero() {
        assertEquals(0f, Waveform(100, ByteArray(10) { 50 }).peak(5_000_000, 6_000_000))
    }

    @Test fun oddSampleRatesDoNotDrift() {
        val acc = PeakAccumulator(sampleRate = 22_050, channels = 1)
        repeat(600) { acc.add(ShortArray(22_050)) } // 10 minutes
        assertEquals(60_000, acc.finish().peaks.size)
    }
}
