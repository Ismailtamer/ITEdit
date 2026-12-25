package dev.itedit.core.project

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Song mode (lyrics over music): makes the sound easier for Whisper and primes it with the lyrics. */
object SongPrep {
    private const val RATE = Transcripts.WHISPER_RATE.toDouble()

    /**
     * Keeps the voice band (about 150 Hz to 4 kHz) of 16 kHz mono [pcm], cutting bass, kick drums and cymbals that
     * bury sung words, then levels it so quiet verses are not lost next to loud choruses. New array; input untouched.
     */
    fun voiceBand(pcm: FloatArray): FloatArray {
        val out = bandPass(pcm)
        var peak = 0f
        for (v in out) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
        if (peak > 1e-4f) { val g = 0.9f / peak; for (i in out.indices) out[i] *= g }
        return out
    }

    internal fun bandPass(pcm: FloatArray): FloatArray = biquad(biquad(pcm, 150.0, high = true), 4_000.0, high = false)

    /** One Butterworth (Q = 1/sqrt 2) high- or low-pass section. */
    private fun biquad(x: FloatArray, hz: Double, high: Boolean): FloatArray {
        val w = 2 * PI * hz / RATE
        val alpha = sin(w) / (2 * (1 / sqrt(2.0)))
        val c = cos(w)
        val b0: Double; val b1: Double; val b2: Double
        if (high) { b0 = (1 + c) / 2; b1 = -(1 + c); b2 = (1 + c) / 2 } else { b0 = (1 - c) / 2; b1 = 1 - c; b2 = (1 - c) / 2 }
        val a0 = 1 + alpha; val a1 = -2 * c; val a2 = 1 - alpha
        val y = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val xi = x[i].toDouble()
            val yi = (b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = xi; y2 = y1; y1 = yi
            y[i] = yi.toFloat()
        }
        return y
    }

    /**
     * A Whisper prompt from the lyrics: distinct lines (choruses once) up to [maxChars], so the model leans toward
     * the singer's words and spelling. Null when there are no lyrics.
     */
    fun lyricsPrompt(script: String, maxChars: Int = 320): String? {
        val seen = HashSet<String>()
        val lines = ScriptAlign.plainText(script).lines().map { it.trim() }.filter { it.isNotEmpty() && seen.add(ScriptAlign.key(it)) }
        val text = buildString {
            for (l in lines) { if (isNotEmpty() && length + l.length + 1 > maxChars) break; if (isNotEmpty()) append(' '); append(l) }
        }.take(maxChars)
        return text.ifBlank { null }
    }
}
