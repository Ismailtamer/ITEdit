package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Looks of the audio visualizer layer. */
@Serializable
enum class VizKind(val label: String) {
    BARS("Bars"), MIRROR("Mirror bars"), LINE("Wave line"), FILLED("Filled wave"), CIRCLE("Circle"), DOTS("Dots"), BLOCKS("Blocks"),
}

/**
 * An audio visualizer drawn as a title layer. Colour (top) and gradient colour (bottom) are the title's own; size
 * is its height as a fraction of the frame. [sourceKey]/[sourceUri] name the audio to analyse (a media file), and
 * [offsetUs] is where that audio is at the layer's start.
 */
@Serializable
data class VizStyle(
    val kind: VizKind = VizKind.BARS,
    val sourceKey: String = "",
    val sourceUri: String = "",
    val offsetUs: Long = 0,
    /** Number of bars, dots or points. */
    val bands: Int = 32,
    /** Gain on the bands, 0.2..3. */
    val sensitivity: Float = 1f,
    /** Smoothing over time, 0 = twitchy, 1 = very smooth. */
    val smoothing: Float = 0.5f,
    /** Bar width as a share of its slot, 0.1..1. */
    val thickness: Float = 0.6f,
    /** Layer width as a fraction of the frame width. */
    val widthFraction: Float = 0.8f,
    /** Colour each bar along the rainbow instead of the layer colours. */
    val rainbow: Boolean = false,
    /** Soft glow around the shapes. */
    val glow: Boolean = false,
    /** Rounded bar ends. */
    val rounded: Boolean = true,
    /** Slowly turn the circle style (turns per minute). */
    val spin: Float = 0f,
) {
    val bandCount: Int get() = bands.coerceIn(MIN_BANDS, MAX_BANDS)

    companion object {
        const val MIN_BANDS = 8
        const val MAX_BANDS = 96
    }
}

/** Band levels (0..255) of an audio file, [fps] frames a second, [bands] log-spaced bands from low to high pitch. */
class SpectrumTrack(val bands: Int, val fps: Int, private val data: ByteArray) {
    val frames: Int get() = data.size / bands

    private fun at(frame: Int, band: Int): Float = (data[frame.coerceIn(0, frames - 1) * bands + band].toInt() and 0xFF) / 255f

    /**
     * Levels 0..1 for [count] bars at [timeUs] of the audio. Smoothing averages the frames just before it with
     * fading weights (no state, so preview and export agree); [sensitivity] is a gain.
     */
    fun levels(timeUs: Long, count: Int, sensitivity: Float, smoothing: Float): FloatArray {
        val out = FloatArray(count)
        if (frames == 0 || timeUs < 0) return out
        val frame = (timeUs * fps / 1_000_000L).toInt()
        if (frame >= frames) return out
        val taps = 1 + (smoothing.coerceIn(0f, 1f) * 8).roundToInt()
        var wsum = 0f
        for (k in 0 until taps) {
            val f = frame - k
            if (f < 0) continue
            val wk = 0.6f.pow(k)
            wsum += wk
            for (i in 0 until count) {
                // Resample the stored bands onto [count] bars.
                val x = if (count == 1) 0f else i * (bands - 1f) / (count - 1f)
                val lo = x.toInt().coerceAtMost(bands - 1)
                val hi = (lo + 1).coerceAtMost(bands - 1)
                out[i] += wk * (at(f, lo) + (at(f, hi) - at(f, lo)) * (x - lo))
            }
        }
        for (i in 0 until count) out[i] = (out[i] / wsum * sensitivity).coerceIn(0f, 1f)
        return out
    }

    fun encode(): ByteArray = ByteArray(HEADER + data.size).also {
        it[0] = 'S'.code.toByte(); it[1] = 'P'.code.toByte(); it[2] = bands.toByte(); it[3] = fps.toByte()
        data.copyInto(it, HEADER)
    }

    companion object {
        private const val HEADER = 4
        fun decode(bytes: ByteArray): SpectrumTrack? {
            if (bytes.size < HEADER || bytes[0] != 'S'.code.toByte() || bytes[1] != 'P'.code.toByte()) return null
            val bands = bytes[2].toInt() and 0xFF
            val fps = bytes[3].toInt() and 0xFF
            if (bands == 0 || fps == 0 || (bytes.size - HEADER) % bands != 0) return null
            return SpectrumTrack(bands, fps, bytes.copyOfRange(HEADER, bytes.size))
        }
    }
}

/**
 * Streams mono-mixed PCM through a Hann-windowed FFT, one frame per 1/[fps] s, and keeps [bands] log-spaced band
 * levels (dB scaled to 0..1, with a gentle treble lift so highs show). Feed it with [add]; read with [finish].
 */
class SpectrumAnalyzer(private val sampleRate: Int, private val channels: Int, private val fps: Int = FPS, private val bands: Int = BANDS) {
    private val ring = FloatArray(N)
    private var pos = 0
    private val hann = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val hop = (sampleRate.toDouble() / fps).coerceAtLeast(1.0)
    private val out = java.io.ByteArrayOutputStream()
    private var sinceHop = 0.0
    private var channel = 0
    private var acc = 0f

    // Bin range of each band.
    private val lo = IntArray(bands)
    private val hi = IntArray(bands)
    private val tilt = FloatArray(bands)

    init {
        val top = minOf(14_000.0, sampleRate / 2.0 - 1)
        val binHz = sampleRate.toDouble() / N
        for (b in 0 until bands) {
            val f0 = 40.0 * (top / 40.0).pow(b.toDouble() / bands)
            val f1 = 40.0 * (top / 40.0).pow((b + 1.0) / bands)
            lo[b] = (f0 / binHz).toInt().coerceIn(1, N / 2 - 1)
            hi[b] = maxOf(lo[b] + 1, (f1 / binHz).toInt()).coerceAtMost(N / 2)
            tilt[b] = (3.0 * ln(sqrt(f0 * f1) / 500.0) / ln(2.0)).toFloat()
        }
    }

    /** Adds [count] interleaved 16-bit samples. */
    fun add(pcm: ShortArray, count: Int) {
        for (i in 0 until count) {
            acc += pcm[i] / 32768f
            if (++channel == channels) {
                push(acc / channels)
                acc = 0f
                channel = 0
            }
        }
    }

    private fun push(sample: Float) {
        ring[pos] = sample
        pos = (pos + 1) % N
        sinceHop += 1.0
        if (sinceHop >= hop) {
            sinceHop -= hop
            frame()
        }
    }

    private fun frame() {
        for (i in 0 until N) { re[i] = ring[(pos + i) % N] * hann[i]; im[i] = 0f }
        fft(re, im)
        for (b in 0 until bands) {
            var sum = 0f
            for (k in lo[b] until hi[b]) sum += sqrt(re[k] * re[k] + im[k] * im[k])
            val mag = sum / (hi[b] - lo[b]) / (N / 4f)
            val db = 20f * log10(mag + 1e-9f) + tilt[b]
            out.write((((db + 72f) / 72f).coerceIn(0f, 1f) * 255f).roundToInt())
        }
    }

    fun finish() = SpectrumTrack(bands, fps, out.toByteArray())

    companion object {
        const val N = 2048
        const val FPS = 30
        const val BANDS = 64

        /** In-place radix-2 FFT; sizes are powers of two. */
        fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang).toFloat()
                val wi = sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f
                    var ci = 0f
                    for (k in 0 until len / 2) {
                        val a = i + k
                        val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci
                        val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi
                        re[a] += xr; im[a] += xi
                        val nr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
