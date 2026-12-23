package dev.itedit.core.project

import kotlin.math.max
import kotlin.math.min

/**
 * Pure math around the AI fill (P3-08c): which square of the picture the model sees, and how pictures and marks are
 * packed for MI-GAN (512 x 512, input = mask - 0.5 then RGB x mask in -1..1, output RGB in -1..1; mask 1 keeps, 0 fills).
 */
object Inpainting {
    const val SIDE = 512
    private const val HOLE = 0.002f

    /** Square window (x, y, side) in a [w] x [h] picture around the marked pixels with room to read context; null when nothing is marked. */
    fun window(mask: FloatArray, w: Int, h: Int): IntArray? {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x] >= HOLE) {
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
        }
        if (x1 < 0) return null
        val side = min(max(max(x1 - x0 + 1, y1 - y0 + 1) * 2, 64), min(w, h))
        val x = ((x0 + x1 + 1) / 2 - side / 2).coerceIn(0, w - side)
        val y = ((y0 + y1 + 1) / 2 - side / 2).coerceIn(0, h - side)
        return intArrayOf(x, y, side)
    }

    /** True where the model must paint, for a [mask] resampled to [SIDE] x [SIDE] by the caller. */
    fun holes(mask: FloatArray): BooleanArray = BooleanArray(mask.size) { mask[it] >= HOLE }

    /** Model input, channels first: mask - 0.5, then R, G, B scaled to -1..1 and zeroed inside the holes. */
    fun pack(argb: IntArray, hole: BooleanArray): FloatArray {
        val n = SIDE * SIDE
        val out = FloatArray(4 * n)
        for (i in 0 until n) {
            val keep = if (hole[i]) 0f else 1f
            out[i] = keep - 0.5f
            val c = argb[i]
            out[n + i] = (((c shr 16) and 0xFF) / 127.5f - 1f) * keep
            out[2 * n + i] = (((c shr 8) and 0xFF) / 127.5f - 1f) * keep
            out[3 * n + i] = ((c and 0xFF) / 127.5f - 1f) * keep
        }
        return out
    }

    /** Model output (3 x [SIDE] x [SIDE], channels first, -1..1) as opaque ARGB pixels. */
    fun unpack(out: FloatArray): IntArray {
        val n = SIDE * SIDE
        fun ch(v: Float) = ((v + 1f) * 127.5f + 0.5f).toInt().coerceIn(0, 255)
        return IntArray(n) { i -> (0xFF shl 24) or (ch(out[i]) shl 16) or (ch(out[n + i]) shl 8) or ch(out[2 * n + i]) }
    }
}
