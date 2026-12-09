package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.subtitle.SubtitleCue

/** Captions to burn into an export: cues in timeline time, their track style and the loaded font. */
data class BurnInCaptions(val cues: List<SubtitleCue>, val style: SubtitleStyle, val typeface: Typeface?)

/**
 * Draws the active caption into a transparent frame-sized bitmap, matching the editor's preview overlay:
 * same size fraction, color, outline and vertical position. Only the current cue's bitmap is kept, so cost is per cue,
 * not per frame.
 */
@OptIn(UnstableApi::class)
internal class CaptionOverlay(
    private val captions: BurnInCaptions,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {

    private val sorted = captions.cues.sortedBy { it.startUs }
    private val empty: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private var cached: Pair<SubtitleCue, Bitmap>? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val cue = sorted.firstOrNull { presentationTimeUs >= it.startUs && presentationTimeUs < it.endUs }
            ?: return empty
        cached?.let { (c, bmp) -> if (c == cue) return bmp }
        val bmp = render(cue.text)
        cached = cue to bmp
        return bmp
    }

    private fun render(text: String): Bitmap {
        val look = captions.style
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = captions.typeface ?: Typeface.DEFAULT_BOLD
            textSize = look.sizeFraction * height
        }
        val maxWidth = (width * 0.9f).toInt()
        fun layout(p: TextPaint) = StaticLayout.Builder.obtain(text, 0, text.length, p, maxWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        val fill = layout(TextPaint(paint).apply { color = look.color })
        val top = (look.positionY * height - fill.height / 2f).coerceIn(0f, (height - fill.height).toFloat().coerceAtLeast(0f))
        canvas.translate((width - maxWidth) / 2f, top)
        if (look.outlineFraction > 0f) {
            val stroke = TextPaint(paint).apply {
                color = look.outlineColor
                style = Paint.Style.STROKE
                strokeWidth = look.outlineFraction * height * 2
                strokeJoin = Paint.Join.ROUND
            }
            layout(stroke).draw(canvas)
        }
        fill.draw(canvas)
        return bmp
    }

    companion object {
        fun effect(captions: BurnInCaptions, width: Int, height: Int) =
            OverlayEffect(listOf<TextureOverlay>(CaptionOverlay(captions, width, height)))
    }
}
