package dev.itedit.core.project

/**
 * Keeps super-resolution faithful: one back-projection step. The enlarged picture is shrunk back to the source
 * size; the difference to the real source pixels is added back (smoothly enlarged). Afterwards shrinking the result
 * gives the source again, so faces, skin tone and shapes cannot drift; the network only adds fine detail on top.
 * Pure maths on ARGB pixels, no Android.
 */
object FaithfulSr {

    /** Corrects [sr] (size [w]*[scale] x [h]*[scale]) in place so that its [scale]-box average matches [src] ([w] x [h]). */
    fun backProject(sr: IntArray, src: IntArray, w: Int, h: Int, scale: Int, strength: Float = 1f) {
        require(sr.size == w * h * scale * scale && src.size == w * h)
        val bw = w * scale
        val area = (scale * scale).toFloat()
        // Residual per source pixel and channel: source minus the average of the result's scale x scale block.
        val res = Array(3) { FloatArray(w * h) }
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until scale) {
                val row = (y * scale + dy) * bw + x * scale
                for (dx in 0 until scale) {
                    val c = sr[row + dx]
                    r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
                }
            }
            val s = src[y * w + x]
            val i = y * w + x
            res[0][i] = (s shr 16 and 255) - r / area
            res[1][i] = (s shr 8 and 255) - g / area
            res[2][i] = (s and 255) - b / area
        }
        // Add the residual back, bilinearly enlarged so block edges do not show.
        val inv = 1f / scale
        for (py in 0 until h * scale) {
            val fy = ((py + 0.5f) * inv - 0.5f).coerceIn(0f, (h - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, h - 1); val ty = fy - y0
            for (px in 0 until bw) {
                val fx = ((px + 0.5f) * inv - 0.5f).coerceIn(0f, (w - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, w - 1); val tx = fx - x0
                val c = sr[py * bw + px]
                var out = c and (255 shl 24)
                for (ch in 0..2) {
                    val a = res[ch]
                    val d = (a[y0 * w + x0] * (1 - tx) + a[y0 * w + x1] * tx) * (1 - ty) +
                        (a[y1 * w + x0] * (1 - tx) + a[y1 * w + x1] * tx) * ty
                    val shift = 16 - 8 * ch
                    val v = ((c shr shift and 255) + d * strength + 0.5f).toInt().coerceIn(0, 255)
                    out = out or (v shl shift)
                }
                sr[py * bw + px] = out
            }
        }
    }
}
