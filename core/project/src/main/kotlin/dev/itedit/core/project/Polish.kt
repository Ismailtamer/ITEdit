package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import kotlin.math.pow

/** One-tap Polish: the pure parts. Sound = Clean audio + loudness, steady = Stabilize, colour = [autoColor]. */
object Polish {
    const val LOUDNESS_LUFS = -16

    data class Choice(val sound: Boolean = true, val colour: Boolean = true, val steady: Boolean = false) {
        val any: Boolean get() = sound || colour || steady
    }

    private const val TARGET_MEAN = 0.42
    private const val TARGET_SPREAD = 0.85
    private fun lin(v: Double) = v.pow(2.2)

    /**
     * Gentle auto colour from the picture's brightness: lifts a dark or dull picture towards a mid mean and a
     * full tonal spread, with a touch of saturation. [samples] are 8-bit luma frames. Null when it already looks
     * balanced, so Polish never makes a good clip worse. Other grade fields of [current] are kept.
     */
    fun autoColor(samples: List<ByteArray>, current: ColorAdjust = ColorAdjust()): ColorAdjust? {
        val hist = IntArray(256)
        var n = 0L
        for (f in samples) for (b in f) { hist[b.toInt() and 0xFF]++; n++ }
        if (n == 0L) return null
        var sum = 0L
        for (i in 0..255) sum += i.toLong() * hist[i]
        val mean = sum.toDouble() / n / 255.0
        fun pct(p: Double): Double {
            var acc = 0L
            for (i in 0..255) { acc += hist[i]; if (acc >= n * p) return i / 255.0 }
            return 1.0
        }
        val spread = (pct(0.98) - pct(0.02)).coerceAtLeast(0.05)
        val brightness = ((lin(TARGET_MEAN) - lin(mean)) / 0.25 * 0.6).coerceIn(-0.4, 0.4).toFloat()
        val contrast = if (spread < TARGET_SPREAD) ((TARGET_SPREAD / spread - 1) * 0.6).coerceIn(0.0, 0.3).toFloat() else 0f
        val next = current.copy(brightness = brightness, contrast = contrast, saturation = 0.08f)
        return if (kotlin.math.abs(brightness) < 0.03f && contrast < 0.03f) null else next
    }
}
