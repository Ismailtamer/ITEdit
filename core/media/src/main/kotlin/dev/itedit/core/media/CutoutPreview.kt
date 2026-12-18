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
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val my = minOf(y * matte.side / h, matte.side - 1) * matte.side
            for (x in 0 until w) {
                val mi = my + minOf(x * matte.side / w, matte.side - 1)
                val p0 = (matte.data[a + mi].toInt() and 255) / 255f
                val p1 = (matte.data[b + mi].toInt() and 255) / 255f
                val alpha = CutoutMath.alpha(p0 + (p1 - p0) * at.frac, cutout)
                val check = if ((x / CELL + y / CELL) % 2 == 0) 0xC8 else 0x96
                val c = src[y * w + x]
                fun mix(s: Int) = (s * alpha + check * (1f - alpha)).toInt()
                out[y * w + x] = (0xFF shl 24) or (mix(c shr 16 and 255) shl 16) or (mix(c shr 8 and 255) shl 8) or mix(c and 255)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val CELL = 12
}
