package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import dev.itedit.core.project.Skeleton

private const val MAX_SIDE = 1400
private const val CACHE_SIZE = 24

private val cache = object : LinkedHashMap<String, List<Path>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Path>>?) = size > CACHE_SIZE
}

/**
 * The pen strokes of the letters in [lines] (one outline path per text line): each line is drawn into a mask, thinned
 * to its centre lines and walked in writing order, then mapped back to the canvas. Lines come one after another,
 * top to bottom. Results are cached by [key] (text, font, size, width) because the export asks for every frame.
 */
internal fun penStrokes(key: String, lines: List<Path>, size: Float, rtl: Boolean): List<Path> = synchronized(cache) {
    // Where each line sits (alignment, spacing, wrapping) is part of the key, not just the text and font.
    val rect = RectF()
    val where = lines.joinToString(";") { l -> l.computeBounds(rect, true); "${rect.left.toInt()},${rect.top.toInt()},${rect.right.toInt()},${rect.bottom.toInt()}" }
    cache.getOrPut("$key|$where|$rtl") { lines.flatMap { lineStrokes(it, size, rtl) } }
}

private fun lineStrokes(line: Path, size: Float, rtl: Boolean): List<Path> {
    val b = RectF()
    line.computeBounds(b, true)
    if (b.width() < 1f || b.height() < 1f) return emptyList()
    val pad = 2
    // At least ~96 px per text height so thin strokes survive, never more than MAX_SIDE a side.
    var scale = (96f / size.coerceAtLeast(1f)).coerceIn(1f, 3f)
    scale = minOf(scale, (MAX_SIDE - 2 * pad) / b.width(), (MAX_SIDE - 2 * pad) / b.height())
    val w = (b.width() * scale).toInt() + 2 * pad
    val h = (b.height() * scale).toInt() + 2 * pad
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
    val c = Canvas(bmp)
    c.translate(pad - b.left * scale, pad - b.top * scale)
    c.scale(scale, scale)
    c.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.BLACK })
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    bmp.recycle()
    val mask = BooleanArray(w * h) { (px[it] ushr 24) > 127 }
    val skel = Skeleton.thin(mask, w, h)
    return Skeleton.strokes(skel, w, h, rtl).map { pts ->
        Path().also { p ->
            pts.forEachIndexed { i, pt ->
                val x = b.left + (pt.x - pad + 0.5f) / scale
                val y = b.top + (pt.y - pad + 0.5f) / scale
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
        }
    }
}
