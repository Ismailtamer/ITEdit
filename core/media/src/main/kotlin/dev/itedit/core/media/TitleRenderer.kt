package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import dev.itedit.core.project.TitleAlign
import dev.itedit.core.project.TitleBlock
import dev.itedit.core.project.TitleShape
import dev.itedit.core.project.TitleAnimation
import dev.itedit.core.project.TitleLayer
import kotlin.math.ceil

/**
 * Draws text titles (P2-09) onto an Android canvas the size of the video frame. The editor preview and the export
 * overlay both call this, so they match.
 */
object TitleRenderer {

    /** Draws every title active at [timeUs]. [fonts] maps a font key to its typeface (null = default bold). */
    fun draw(canvas: Canvas, width: Int, height: Int, layers: List<TitleLayer>, timeUs: Long, fonts: (String?) -> Typeface?) {
        for (layer in layers) if (layer.isActive(timeUs)) drawOne(canvas, width, height, layer, timeUs, fonts(layer.style.fontKey))
    }

    /** A value that changes whenever the drawn picture would; lets the export reuse the last bitmap. */
    fun signature(layers: List<TitleLayer>, timeUs: Long): List<Any> = layers.filter { it.isActive(timeUs) }.map { l ->
        val src = l.sourceAt(timeUs)
        listOf(
            l, TitleAnimation.frame(l.style, timeUs - l.startUs, l.durationUs),
            l.props.x.at(src), l.props.y.at(src), l.props.scale.at(src), l.props.rotation.at(src), l.props.opacity.at(src),
        )
    }

    private fun drawOne(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long, typeface: Typeface?) {
        val style = layer.style
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha).coerceIn(0f, 1f)
        if (alpha <= 0f || style.text.isBlank()) return
        val text = if (anim.chars >= 1f) style.text else style.text.take(ceil(style.text.length * anim.chars).toInt())
        if (text.isEmpty()) return

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface ?: Typeface.DEFAULT_BOLD
            textSize = style.sizeFraction * h
        }
        val maxWidth = (w * 0.9f).toInt().coerceAtLeast(1)
        val alignment = when (style.align) {
            TitleAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TitleAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TitleAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        // Measure the widest line so the box hugs the text; full text width keeps typewriter from jumping.
        val measure = StaticLayout.Builder.obtain(style.text, 0, style.text.length, paint, maxWidth).setAlignment(alignment).build()
        val boxW = (0 until measure.lineCount).maxOf { measure.getLineWidth(it) }.coerceAtLeast(1f)
        val layoutW = ceil(boxW).toInt()
        fun layout(p: TextPaint) = StaticLayout.Builder.obtain(text, 0, text.length, p, layoutW).setAlignment(alignment).build()
        val fill = layout(TextPaint(paint).apply {
            color = style.color
            if (style.shadow) setShadowLayer(h * 0.006f, 0f, h * 0.004f, Color.argb(160, 0, 0, 0))
        })

        val save = canvas.saveLayerAlpha(null, (alpha * 255).toInt())
        canvas.translate(w / 2f + (props.x.at(src) + anim.dx * 2f) * w / 2f, h / 2f + (props.y.at(src) + anim.dy * 2f) * h / 2f)
        canvas.rotate(props.rotation.at(src))
        val s = props.scale.at(src) * anim.scale
        canvas.scale(s, s)
        for (b in style.blocks) drawBlock(canvas, w, h, b, paint.typeface)
        canvas.translate(-layoutW / 2f, -measure.height / 2f)
        style.boxColor?.let { box ->
            val pad = style.sizeFraction * h * 0.35f
            canvas.drawRoundRect(RectF(-pad, -pad * 0.6f, layoutW + pad, measure.height + pad * 0.6f), pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = box })
        }
        if (style.outlineFraction > 0f) {
            layout(TextPaint(paint).apply {
                color = style.outlineColor
                this.style = Paint.Style.STROKE
                strokeWidth = style.outlineFraction * h * 2
                strokeJoin = Paint.Join.ROUND
            }).draw(canvas)
        }
        fill.draw(canvas)
        canvas.restoreToCount(save)
    }
}

/** One extra title layer (P2-20), centered on its offset from the title's center. */
private fun drawBlock(canvas: Canvas, w: Int, h: Int, b: TitleBlock, typeface: Typeface?) {
    val size = b.sizeFraction * h
    val cx = b.offsetX * w
    val cy = b.offsetY * h
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = b.color }
    when (b.shape) {
        TitleShape.BAR -> canvas.drawRoundRect(RectF(cx - size * 12, cy - size / 2, cx + size * 12, cy + size / 2), size / 2, size / 2, fill)
        TitleShape.BOX -> canvas.drawRoundRect(RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), size * 0.15f, size * 0.15f, fill)
        TitleShape.CIRCLE -> canvas.drawCircle(cx, cy, size / 2, fill)
        TitleShape.NONE -> {
            if (b.text.isBlank()) return
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface ?: Typeface.DEFAULT_BOLD
                textSize = size
                color = b.color
            }
            val layout = StaticLayout.Builder.obtain(b.text, 0, b.text.length, p, (w * 0.9f).toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            canvas.save()
            canvas.translate(cx - layout.width / 2f, cy - layout.height / 2f)
            layout.draw(canvas)
            canvas.restore()
        }
    }
}

/** Export overlay for titles: redraws a frame-sized bitmap only when a title's picture changes. */
@OptIn(UnstableApi::class)
internal class TitleOverlay(
    private val layers: List<TitleLayer>,
    private val fonts: Map<String, Typeface>,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {
    private val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private var last: List<Any>? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val sig = TitleRenderer.signature(layers, presentationTimeUs)
        if (sig != last) {
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            TitleRenderer.draw(canvas, width, height, layers, presentationTimeUs) { key -> key?.let(fonts::get) }
            last = sig
        }
        return bitmap
    }

    companion object {
        fun effect(layers: List<TitleLayer>, fonts: Map<String, Typeface>, width: Int, height: Int): OverlayEffect =
            OverlayEffect(listOf<TextureOverlay>(TitleOverlay(layers, fonts, width, height)))
    }
}
