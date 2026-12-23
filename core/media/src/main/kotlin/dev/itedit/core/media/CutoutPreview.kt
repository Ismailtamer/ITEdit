package dev.itedit.core.media

import android.graphics.Bitmap
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.timeline.Cutout

/** A picture of what [cutout] keeps, over a checkerboard, for the editor sheet (same rules as the GPU effect). */
object CutoutPreview {
    fun render(still: Bitmap, matte: Matte, sourceUs: Long, cutout: Cutout): Bitmap {
        val w = still.width
        val h = still.height
        val src = IntArray(w * h).also { still.getPixels(it, 0, w, 0, 0, w, h) }
        val n = matte.side * matte.side
        val at = CutoutMath.frameAt(sourceUs, matte.startUs, matte.stepUs, matte.count)
        val a = at.index * n
        val b = minOf(at.index + 1, matte.count - 1) * n
        val alphas = FloatArray(w * h)
        for (y in 0 until h) {
            val my = minOf(y * matte.side / h, matte.side - 1) * matte.side
            for (x in 0 until w) {
                val mi = my + minOf(x * matte.side / w, matte.side - 1)
                val p0 = (matte.data[a + mi].toInt() and 255) / 255f
                val p1 = (matte.data[b + mi].toInt() and 255) / 255f
                alphas[y * w + x] = CutoutMath.alpha(p0 + (p1 - p0) * at.frac, cutout)
            }
        }
        val soft = (1 + cutout.shadowSoft.coerceIn(0f, 1f) * 0.03f * w).toInt()
        val dx = (cutout.shadowDx * w).toInt()
        val dy = (cutout.shadowDy * h).toInt()
        fun shadowAt(x: Int, y: Int): Float {
            if (cutout.shadow <= 0f) return 0f
            var acc = 0f
            for ((ox, oy) in TAPS) {
                val sx = (x - dx + ox * soft).coerceIn(0, w - 1)
                val sy = (y - dy + oy * soft).coerceIn(0, h - 1)
                acc += alphas[sy * w + sx]
            }
            return CutoutMath.shadowAlpha(acc / TAPS.size, cutout)
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = src[y * w + x]
                val rgb = FloatArray(3) { CutoutMath.matched((c shr (16 - 8 * it) and 255) / 255f, it, cutout) }
                val px = CutoutMath.withShadow(rgb, alphas[y * w + x], shadowAt(x, y))
                val check = if ((x / CELL + y / CELL) % 2 == 0) 0xC8 else 0x96
                fun mix(v: Float, ch: Int) = ((v * px[3] + (check / 255f) * (1f - px[3])) * 255f).toInt().coerceIn(0, 255) shl (16 - 8 * ch)
                out[y * w + x] = (0xFF shl 24) or mix(px[0], 0) or mix(px[1], 1) or mix(px[2], 2)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val CELL = 12
    private val TAPS = listOf(0 to 0, 1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
