package dev.itedit.core.project

/**
 * Colour match (reference look): per-channel histogram matching of a clip's frame to a reference frame, baked into a
 * `.cube` LUT so it plays and exports like any imported look. Pure math, no Android types.
 */
object ColorMatch {
    /** 256-bin red, green and blue histograms of ARGB [pixels]. */
    fun histograms(pixels: IntArray): Array<IntArray> {
        val h = Array(3) { IntArray(256) }
        for (p in pixels) {
            h[0][(p shr 16) and 0xFF]++
            h[1][(p shr 8) and 0xFF]++
            h[2][p and 0xFF]++
        }
        return h
    }

    /**
     * For each channel, the 256 output levels (0..1) that make the [src] histogram look like [ref]'s: the classic CDF
     * match. The result is smoothed so sparse histograms don't make banding, and is monotone.
     */
    fun curves(src: Array<IntArray>, ref: Array<IntArray>): Array<FloatArray> = Array(3) { c ->
        val s = cdf(src[c])
        val r = cdf(ref[c])
        val out = FloatArray(256)
        var j = 0
        for (i in 0 until 256) {
            while (j < 255 && r[j] < s[i]) j++
            out[i] = j / 255f
        }
        smooth(out)
    }

    /** `.cube` text (size^3, red fastest) applying [curves] per channel, mixed with the identity by [strength] (0..1). */
    fun toCube(curves: Array<FloatArray>, strength: Float = 1f, size: Int = 33, title: String = "Matched look"): String {
        val k = strength.coerceIn(0f, 1f)
        val sb = StringBuilder("TITLE \"$title\"\nLUT_3D_SIZE $size\n")
        fun map(c: Int, v: Float): Float {
            val x = v * 255f
            val i = x.toInt().coerceIn(0, 254)
            val t = x - i
            val m = curves[c][i] + (curves[c][i + 1] - curves[c][i]) * t
            return v + (m - v) * k
        }
        val step = 1f / (size - 1)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            sb.append(map(0, r * step)).append(' ').append(map(1, g * step)).append(' ').append(map(2, b * step)).append('\n')
        }
        return sb.toString()
    }

    private fun cdf(h: IntArray): FloatArray {
        val total = h.sum().coerceAtLeast(1).toFloat()
        var acc = 0
        return FloatArray(256) { acc += h[it]; acc / total }
    }

    private fun smooth(a: FloatArray): FloatArray {
        val out = FloatArray(256)
        for (i in 0 until 256) {
            var sum = 0f
            var n = 0
            for (d in -4..4) {
                val k = i + d
                if (k in 0..255) { sum += a[k]; n++ }
            }
            out[i] = sum / n
        }
        // Keep it monotone and pinned so black and white stay put.
        for (i in 1 until 256) if (out[i] < out[i - 1]) out[i] = out[i - 1]
        return out
    }
}
