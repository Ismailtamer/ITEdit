package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.itedit.core.project.VideoCover
import java.io.File

/** Draws a [VideoCover]'s text on a picture and saves covers as JPEG. Arabic-safe: StaticLayout shapes and wraps. */
object CoverPainter {

    /** A mutable copy of [picture] with the cover text on it (or [picture] itself when there is no text). */
    fun paint(picture: Bitmap, cover: VideoCover): Bitmap {
        if (!cover.hasText) return picture
        val out = picture.copy(Bitmap.Config.ARGB_8888, true)
        val box = VideoCover.textLayout(out.width, out.height, cover.textPosition)
        val canvas = Canvas(out)
        val fill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = box.textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = cover.textColor.toInt()
            setShadowLayer(box.textSizePx * 0.12f, 0f, box.textSizePx * 0.05f, 0xA0000000.toInt())
        }
        // Dark text gets a light outline, light text a dark one: crisp on any frame.
        val light = luminance(cover.textColor.toInt()) > 0.5f
        val stroke = TextPaint(fill).apply {
            style = Paint.Style.STROKE
            strokeWidth = box.textSizePx * 0.08f
            strokeJoin = Paint.Join.ROUND
            color = if (light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            clearShadowLayer()
        }
        val text = cover.text.trim()
        val fillLayout = layout(text, fill, box.maxWidthPx)
        val strokeLayout = layout(text, stroke, box.maxWidthPx)
        canvas.save()
        canvas.translate((out.width - box.maxWidthPx) / 2f, box.topFor(fillLayout.height))
        strokeLayout.draw(canvas)
        fillLayout.draw(canvas)
        canvas.restore()
        return out
    }

    /** [picture] placed in a [width] x [height] frame: cropped to fill, or fitted on black like the export. */
    fun frame(picture: Bitmap, width: Int, height: Int, crop: Boolean): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(0xFF000000.toInt())
        val sx = width.toFloat() / picture.width
        val sy = height.toFloat() / picture.height
        val scale = if (crop) maxOf(sx, sy) else minOf(sx, sy)
        val w = picture.width * scale
        val h = picture.height * scale
        val left = (width - w) / 2
        val top = (height - h) / 2
        canvas.drawBitmap(picture, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    fun save(bitmap: Bitmap, file: File, maxSide: Int = Int.MAX_VALUE, quality: Int = 90) {
        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest <= maxSide) bitmap else Bitmap.createScaledBitmap(
            bitmap, bitmap.width * maxSide / longest, bitmap.height * maxSide / longest, true,
        )
        file.parentFile?.mkdirs()
        file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        if (scaled !== bitmap) scaled.recycle()
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.05f)
            .setMaxLines(MAX_LINES)
            .build()

    private fun luminance(argb: Int): Float =
        (0.2126f * (argb shr 16 and 0xFF) + 0.7152f * (argb shr 8 and 0xFF) + 0.0722f * (argb and 0xFF)) / 255f

    private const val MAX_LINES = 3
}
