package dev.itedit.core.project

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Audio peaks for drawing: one unsigned byte (0..255, max |sample|) per 1/[peaksPerSecond] s of source audio.
 * 10 minutes at 100 peaks/s is 60 KB, so whole files stay in memory and on disk cheaply.
 */
class Waveform(val peaksPerSecond: Int, val peaks: ByteArray) {

    /** Peak (0..1) over source time [fromUs, toUs). Returns 0 outside the data. */
    fun peak(fromUs: Long, toUs: Long): Float {
        val a = (fromUs * peaksPerSecond / 1_000_000).toInt().coerceIn(0, peaks.size)
        val b = (toUs * peaksPerSecond / 1_000_000).toInt().coerceIn(a + 1, peaks.size + 1).coerceAtMost(peaks.size)
        var max = 0
        for (i in a until b) max = maxOf(max, peaks[i].toInt() and 0xFF)
        return max / 255f
    }

    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream(peaks.size + 16)
        DataOutputStream(bytes).use {
            it.writeInt(MAGIC)
            it.writeInt(VERSION)
            it.writeInt(peaksPerSecond)
            it.writeInt(peaks.size)
            it.write(peaks)
        }
        return bytes.toByteArray()
    }

    companion object {
        const val DEFAULT_PEAKS_PER_SECOND = 100
        private const val MAGIC = 0x49545746 // "ITWF"
        private const val VERSION = 1

        /** Returns null for anything that is not a complete, current-version waveform file. */
        fun decode(data: ByteArray): Waveform? = runCatching {
            DataInputStream(data.inputStream()).use {
                if (it.readInt() != MAGIC || it.readInt() != VERSION) return null
                val pps = it.readInt()
                val count = it.readInt()
                if (pps <= 0 || count < 0 || count != data.size - 16) return null
                Waveform(pps, ByteArray(count).also { b -> it.readFully(b) })
            }
        }.getOrNull()
    }
}

/**
 * Turns decoded 16-bit PCM (interleaved, any channel count, any sample rate) into [Waveform] peaks.
 * Feed buffers in decode order, then call [finish].
 */
class PeakAccumulator(
    private val sampleRate: Int,
    private val channels: Int,
    private val peaksPerSecond: Int = Waveform.DEFAULT_PEAKS_PER_SECOND,
) {
    private val out = ByteArrayOutputStream()
    private var frames = 0L
    private var peakIndex = 0L
    private var nextBoundary = boundary(1)
    private var channelInFrame = 0
    private var inPeak = false
    private var max = 0

    /** First frame of peak [k]; exact for any sample rate, so peaks never drift (e.g. 22050 Hz). */
    private fun boundary(k: Long): Long = (k * sampleRate + peaksPerSecond - 1) / peaksPerSecond

    fun add(samples: ShortArray, count: Int = samples.size) {
        for (i in 0 until count) {
            val v = samples[i].toInt()
            val mag = if (v < 0) -v else v
            if (mag > max) max = mag
            inPeak = true
            if (++channelInFrame == channels) {
                channelInFrame = 0
                if (++frames >= nextBoundary) flush()
            }
        }
    }

    private fun flush() {
        out.write(minOf(255, max * 255 / Short.MAX_VALUE))
        peakIndex++
        nextBoundary = boundary(peakIndex + 1)
        inPeak = false
        max = 0
    }

    fun finish(): Waveform {
        if (inPeak) flush()
        return Waveform(peaksPerSecond, out.toByteArray())
    }
}
