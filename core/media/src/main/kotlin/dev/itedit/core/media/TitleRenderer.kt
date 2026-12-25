package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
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
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.TextFxMath
import dev.itedit.core.project.TextReveal
import dev.itedit.core.project.TextSparkle
import dev.itedit.core.project.TitleAlign
import dev.itedit.core.project.TitleBlock
import dev.itedit.core.project.TitleShape
import dev.itedit.core.project.TitleAnimation
import dev.itedit.core.project.TitleLayer
import kotlin.math.ceil
import kotlin.math.min

/**
 * Draws text titles (P2-09) onto an Android canvas the size of the video frame. The editor preview and the export
 * overlay both call this, so they match.
 */
object TitleRenderer {

    /**
     * Draws every title active at [timeUs]. [fonts] maps a font key to its typeface (null = default bold); [logos]
     * maps a brand-kit logo key to its picture (P3-08a).
     */
    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        layers: List<TitleLayer>,
        timeUs: Long,
        logos: (String) -> Bitmap? = { null },
        stickers: StickerFrames? = null,
        fonts: (String?) -> Typeface?,
    ) {
        for (layer in layers) {
            if (!layer.isActive(timeUs)) continue
            val logo = layer.style.logo
            val sticker = layer.style.sticker
            when {
                layer.style.viz != null -> drawViz(canvas, width, height, layer, timeUs)
                logo != null -> drawLogo(canvas, width, height, layer, timeUs, logos(logo))
                sticker != null -> drawLogo(canvas, width, height, layer, timeUs, stickers?.frame(sticker, timeUs - layer.startUs))
                else -> drawOne(canvas, width, height, layer, timeUs, fonts(layer.style.fontKey))
            }
        }
    }

    /** An audio visualizer layer: the spectrum of its audio at this moment, [TitleStyle.sizeFraction] tall. */
    private fun drawViz(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long) {
        val style = layer.style
        val viz = style.viz ?: return
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha * style.opacity).coerceIn(0f, 1f)
        if (alpha <= 0f) return
        val local = timeUs - layer.startUs
        val track = SpectrumStore.track(viz.sourceKey)
        // While the audio is still being analysed, a low resting wave shows where the layer sits.
        val levels = track?.levels(viz.offsetUs + local, viz.bandCount, viz.sensitivity, viz.smoothing) ?: FloatArray(viz.bandCount) { 0.08f }
        val bw = w * viz.widthFraction
        val bh = style.sizeFraction * h
        val save = canvas.saveLayerAlpha(null, (alpha * 255).toInt())
        canvas.translate(w / 2f + (props.x.at(src) + anim.dx * 2f) * w / 2f, h / 2f + (props.y.at(src) + anim.dy * 2f) * h / 2f)
        canvas.rotate(props.rotation.at(src) + anim.rotation)
        val s = props.scale.at(src) * anim.scale
        canvas.scale(s * anim.scaleX, s)
        style.boxColor?.let { box ->
            val px = style.boxPadX * bh
            val py = style.boxPadY * bh
            val rect = RectF(-bw / 2 - px, -bh / 2 - py, bw / 2 + px, bh / 2 + py)
            val r = (style.boxRadius * bh).coerceAtMost(rect.height() / 2f)
            canvas.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = box })
        }
        VizPainter.draw(canvas, viz, levels, bw, bh, style.color, style.gradientColor ?: style.color, local / 1_000_000f)
        canvas.restoreToCount(save)
    }

    /** A logo or sticker layer: the picture (tinted in the layer color for one-colour icons), [TitleStyle.sizeFraction] tall, on its plate (the background box) when set. */
    private fun drawLogo(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long, bitmap: Bitmap?) {
        val style = layer.style
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha * style.opacity).coerceIn(0f, 1f)
        if (alpha <= 0f || bitmap == null) return
        val size = style.sizeFraction * h
        val lw = size * style.logoAspect
        val save = canvas.saveLayerAlpha(null, (alpha * 255).toInt())
        canvas.translate(w / 2f + (props.x.at(src) + anim.dx * 2f) * w / 2f, h / 2f + (props.y.at(src) + anim.dy * 2f) * h / 2f)
        canvas.rotate(props.rotation.at(src) + anim.rotation)
        val s = props.scale.at(src) * anim.scale
        canvas.scale(s * anim.scaleX, s)
        style.boxColor?.let { box ->
            val px = style.boxPadX * size
            val py = style.boxPadY * size
            val rect = RectF(-lw / 2 - px, -size / 2 - py, lw / 2 + px, size / 2 + py)
            val r = (style.boxRadius * size).coerceAtMost(rect.height() / 2f)
            canvas.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = box })
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (style.stickerTint) paint.colorFilter = PorterDuffColorFilter(style.color, PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(bitmap, null, RectF(-lw / 2, -size / 2, lw / 2, size / 2), paint)
        canvas.restoreToCount(save)
    }

    /** A value that changes whenever the drawn picture would; lets the export reuse the last bitmap. */
    fun signature(layers: List<TitleLayer>, timeUs: Long): List<Any> = layers.filter { it.isActive(timeUs) }.map { l ->
        val src = l.sourceAt(timeUs)
        listOf(
            l, TitleAnimation.frame(l.style, timeUs - l.startUs, l.durationUs),
            l.props.x.at(src), l.props.y.at(src), l.props.scale.at(src), l.props.rotation.at(src), l.props.opacity.at(src),
            // Animated stickers change every frame (30 fps is plenty for Lottie emoji).
            if (l.style.sticker?.let(ElementCatalog::isAnimated) == true || l.style.viz != null) (timeUs - l.startUs) / 33_333 else 0L,
            // Special effects move every frame.
            if (l.style.fx?.isAnimated == true) timeUs - l.startUs else 0L,
            // New analysis data changes what a visualizer draws.
            if (l.style.viz != null && SpectrumStore.track(l.style.viz!!.sourceKey) != null) 1 else 0,
        )
    }

    /** Half width and half height in pixels of [layer]'s box before its scale (text box, or a square for pictures). */
    fun halfExtents(w: Int, h: Int, layer: TitleLayer, typeface: Typeface?): Pair<Float, Float> {
        val style = layer.style
        val size = style.sizeFraction * h
        var halfW = h * 0.12f
        var halfH = h * 0.12f
        style.viz?.let { halfW = w * it.widthFraction / 2f; halfH = size / 2f }
        if (style.shownText.isNotBlank()) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface ?: Typeface.DEFAULT_BOLD
                textSize = size
                letterSpacing = style.letterSpacing
            }
            val t = style.shownText
            val layout = StaticLayout.Builder.obtain(t, 0, t.length, paint, (w * 0.9f).toInt().coerceAtLeast(1)).build()
            halfW = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) } / 2f + style.boxPadX * size
            halfH = layout.height / 2f + style.boxPadY * size
        }
        return halfW to halfH
    }

    /** Whether the point ([px], [py]) of a [w] x [h] frame lies on [layer] at [timeUs] (text box, or a square for pictures). */
    fun hits(w: Int, h: Int, layer: TitleLayer, timeUs: Long, typeface: Typeface?, px: Float, py: Float): Boolean {
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val s = props.scale.at(src).coerceAtLeast(0.01f)
        val dx = px - (w / 2f + props.x.at(src) * w / 2f)
        val dy = py - (h / 2f + props.y.at(src) * h / 2f)
        val rad = Math.toRadians(-props.rotation.at(src).toDouble())
        val rx = (dx * Math.cos(rad) - dy * Math.sin(rad)).toFloat() / s
        val ry = (dx * Math.sin(rad) + dy * Math.cos(rad)).toFloat() / s
        val (halfW, halfH) = halfExtents(w, h, layer, typeface)
        // A little slack so a thumb can land on small text.
        val slack = h * 0.02f
        return kotlin.math.abs(rx) <= halfW + slack && kotlin.math.abs(ry) <= halfH + slack
    }

    private fun drawOne(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long, typeface: Typeface?) {
        val style = layer.style
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha * style.opacity).coerceIn(0f, 1f)
        val full = style.shownText
        // A title may be shapes only (Elements, P3-06c): then only its layers draw.
        val hasText = full.isNotBlank()
        if (alpha <= 0f || (!hasText && style.blocks.isEmpty())) return
        val text = if (anim.chars >= 1f) full else full.take(ceil(full.length * anim.chars).toInt())
        if (hasText && text.isEmpty()) return

        val size = style.sizeFraction * h
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface ?: Typeface.DEFAULT_BOLD
            textSize = size
            letterSpacing = style.letterSpacing
            isFakeBoldText = style.bold
            textSkewX = if (style.italic) -0.22f else 0f
            isUnderlineText = style.underline
        }
        val maxWidth = (w * 0.9f).toInt().coerceAtLeast(1)
        val alignment = when (style.align) {
            TitleAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TitleAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TitleAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        fun build(t: String, p: TextPaint, width: Int) = StaticLayout.Builder.obtain(t, 0, t.length, p, width)
            .setAlignment(alignment).setLineSpacing(0f, style.lineSpacing.coerceIn(0.5f, 3f)).build()
        // Measure the widest line so the box hugs the text; full text width keeps typewriter from jumping.
        val measure = build(full, paint, maxWidth)
        val boxW = (0 until measure.lineCount).maxOf { measure.getLineWidth(it) }.coerceAtLeast(1f)
        val layoutW = ceil(boxW).toInt()
        fun layout(p: TextPaint) = build(text, p, layoutW)

        val save = canvas.saveLayerAlpha(null, (alpha * 255).toInt())
        canvas.translate(w / 2f + (props.x.at(src) + anim.dx * 2f) * w / 2f, h / 2f + (props.y.at(src) + anim.dy * 2f) * h / 2f)
        canvas.rotate(props.rotation.at(src) + anim.rotation)
        val fx = style.fx?.takeIf { it.isOn }
        val local = timeUs - layer.startUs
        val s = props.scale.at(src) * anim.scale * (fx?.let { TextFxMath.cameraScale(it, local, layer.durationUs) } ?: 1f)
        canvas.scale(s * anim.scaleX, s)
        for (b in style.blocks) drawBlock(canvas, w, h, b, paint.typeface)
        if (!hasText) {
            canvas.restoreToCount(save)
            return
        }
        canvas.translate(-layoutW / 2f, -measure.height / 2f)
        style.boxColor?.let { box ->
            val px = style.boxPadX * size
            val py = style.boxPadY * size
            val rect = RectF(-px, -py, layoutW + px, measure.height + py)
            val r = (style.boxRadius * size).coerceAtMost(rect.height() / 2f)
            canvas.drawRoundRect(rect, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = box })
        }
        val reveal = fx?.takeIf { it.reveal != TextReveal.NONE }
        val p = if (reveal != null) TextFxMath.revealProgress(reveal, local, layer.durationUs) else 1f
        val pulse = if (fx?.sparkle == TextSparkle.PULSE) TextFxMath.pulse(local / 1e6f, fx.sparkleSpeed) else null
        fun letters() {
            (style.glowColor ?: fx?.takeIf { pulse != null }?.sparkleColor)?.let { glow ->
                val gp = TextPaint(paint).apply {
                    color = glow
                    maskFilter = BlurMaskFilter(size * 0.22f * (0.6f + 0.8f * (pulse ?: 0.5f)), BlurMaskFilter.Blur.NORMAL)
                    if (pulse != null) this.alpha = (255 * (0.35f + 0.65f * pulse)).toInt().coerceIn(0, 255) * Color.alpha(glow) / 255
                }
                layout(gp).draw(canvas)
                layout(gp).draw(canvas)
            }
            val shadowOn = style.shadow && Color.alpha(style.shadowColor) > 0
            if (shadowOn && style.shadowBlur <= 0f) {
                // Hard shadow: a solid copy of the letters, offset.
                canvas.save()
                canvas.translate(style.shadowDx * h, style.shadowDy * h)
                layout(TextPaint(paint).apply { color = style.shadowColor }).draw(canvas)
                canvas.restore()
            }
            if (style.outlineFraction > 0f) {
                layout(TextPaint(paint).apply {
                    color = style.outlineColor
                    this.style = Paint.Style.STROKE
                    strokeWidth = style.outlineFraction * h * 2
                    strokeJoin = Paint.Join.ROUND
                    if (shadowOn && style.shadowBlur > 0f) setShadowLayer(style.shadowBlur * h, style.shadowDx * h, style.shadowDy * h, style.shadowColor)
                }).draw(canvas)
            }
            val fill = layout(TextPaint(paint).apply {
                color = style.color
                style.gradientColor?.let { bottom ->
                    shader = LinearGradient(0f, 0f, 0f, measure.height.toFloat(), style.color, bottom, Shader.TileMode.CLAMP)
                }
                if (shadowOn && style.shadowBlur > 0f && style.outlineFraction <= 0f) {
                    setShadowLayer(style.shadowBlur * h, style.shadowDx * h, style.shadowDy * h, style.shadowColor)
                }
            })
            fill.draw(canvas)
        }
        if (p >= 1f) letters() else {
            val a = TextFxMath.fillAlpha(p)
            if (a > 0f) {
                val inner = canvas.saveLayerAlpha(null, (a * 255).toInt())
                letters()
                canvas.restoreToCount(inner)
            }
        }
        if (fx != null) {
            val lines = textLines(build(full, paint, layoutW), paint, full)
            val outline = Path().also { o -> lines.forEach { o.addPath(it) } }
            if (reveal != null && p < 1f) drawTrace(canvas, lines, reveal, p, style.color, size, textRtl(full))
            if (fx.sparkle == TextSparkle.GLITTER || fx.sparkle == TextSparkle.SHIMMER) {
                drawSparkle(canvas, outline, fx, local / 1e6f, layoutW.toFloat(), measure.height.toFloat(), size)
            }
        }
        canvas.restoreToCount(save)
    }
}

/** Outline of each line of [layout] in layout coordinates (for trace, glitter clipping and shimmer). */
private fun textLines(layout: StaticLayout, paint: TextPaint, text: String): List<Path> = (0 until layout.lineCount).mapNotNull { i ->
    val run = text.substring(layout.getLineStart(i), layout.getLineEnd(i).coerceAtMost(text.length)).trimEnd('\n')
    if (run.isEmpty()) return@mapNotNull null
    // Whole runs are shaped together, so joined Arabic letters keep their forms.
    Path().also { paint.getTextPath(run, 0, run.length, layout.getLineLeft(i), layout.getLineBaseline(i).toFloat(), it) }
}

/** Whether the first letter with a direction reads right to left (Arabic, Hebrew). */
private fun textRtl(text: String): Boolean {
    for (c in text) when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        else -> {}
    }
    return false
}

/** Splits [path] into its closed outlines (one per letter shape or hole). */
private fun contours(path: Path): List<Path> {
    val measure = PathMeasure(path, false)
    val out = ArrayList<Path>()
    do {
        val len = measure.length
        if (len <= 0f) continue
        val piece = Path()
        measure.getSegment(0f, len, piece, true)
        out += piece
    } while (measure.nextContour())
    return out
}

/**
 * Trim-paths reveal: each outline is drawn along its length as the pieces' own progress grows, in reading order,
 * with a pen dot on the leading point. Blueprint also shows the whole outline faintly ahead of the pen.
 */
private fun drawTrace(canvas: Canvas, lines: List<Path>, fx: TextFx, p: Float, textColor: Int, size: Float, rtl: Boolean) {
    // Line by line, each in reading order, so the pen never jumps between lines.
    val pieces = lines.flatMap { line ->
        contours(line).map { it to RectF().also { r -> it.computeBounds(r, true) } }
            .sortedBy { (_, r) -> if (rtl) -r.centerX() else r.centerX() }
    }
    val color = fx.traceColor ?: textColor
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (fx.traceWidth * size).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    if (fx.reveal == TextReveal.BLUEPRINT) {
        val faint = Paint(stroke).apply { alpha = 60; strokeWidth = (stroke.strokeWidth * 0.5f).coerceAtLeast(1f) }
        for ((c, _) in pieces) canvas.drawPath(c, faint)
    }
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE }
    val pos = FloatArray(2)
    val part = Path()
    for ((i, piece) in pieces.withIndex()) {
        val q = TextFxMath.pieceProgress(p, i, pieces.size)
        if (q <= 0f) continue
        val m = PathMeasure(piece.first, true)
        val len = m.length
        part.rewind()
        m.getSegment(0f, len * q, part, true)
        canvas.drawPath(part, stroke)
        if (q < 1f && m.getPosTan(len * q, pos, null)) canvas.drawCircle(pos[0], pos[1], stroke.strokeWidth * 1.1f, dot)
    }
}

/** Glitter stars on the letters, or a shine band sweeping across them; drawn clipped to the letters where it matters. */
private fun drawSparkle(canvas: Canvas, textPath: Path, fx: TextFx, t: Float, w: Float, h: Float, size: Float) {
    val color = fx.sparkleColor
    if (fx.sparkle == TextSparkle.SHIMMER) {
        val x = TextFxMath.shimmerPos(t, fx.sparkleSpeed) * w
        val band = size * 1.2f
        val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(x - band, 0f, x + band, 0f, intArrayOf(0x00FFFFFF and color, color, 0x00FFFFFF and color), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            alpha = (180 * fx.sparkleAmount.coerceIn(0.2f, 1.5f)).toInt().coerceIn(0, 255)
        }
        canvas.save()
        canvas.clipPath(textPath)
        canvas.drawRect(x - band, -size, x + band, h + size, shine)
        canvas.restore()
        return
    }
    val sparks = TextFxMath.sparks(TextFxMath.sparkCount(fx.sparkleAmount))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val star = Path()
    for ((i, s) in sparks.withIndex()) {
        val k = TextFxMath.twinkle(s.phase, t, fx.sparkleSpeed)
        if (k <= 0.02f) continue
        val r = size * 0.28f * s.size * k
        star.rewind()
        star.moveTo(0f, -r); star.quadTo(0f, 0f, r, 0f); star.quadTo(0f, 0f, 0f, r); star.quadTo(0f, 0f, -r, 0f); star.quadTo(0f, 0f, 0f, -r)
        canvas.save()
        // Two in three stars sit on the letters; the rest float free in the box.
        if (i % 3 != 0) canvas.clipPath(textPath)
        canvas.translate(s.u * w, s.v * h)
        paint.alpha = (255 * min(1f, k * 1.4f)).toInt()
        canvas.drawPath(star, paint)
        canvas.restore()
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
    private val logos: Map<String, Bitmap>,
    private val stickers: StickerFrames?,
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
            TitleRenderer.draw(canvas, width, height, layers, presentationTimeUs, { logos[it] }, stickers) { key -> key?.let(fonts::get) }
            last = sig
        }
        return bitmap
    }

    companion object {
        fun effect(layers: List<TitleLayer>, fonts: Map<String, Typeface>, logos: Map<String, Bitmap>, stickers: StickerFrames?, width: Int, height: Int): OverlayEffect =
            OverlayEffect(listOf<TextureOverlay>(TitleOverlay(layers, fonts, logos, stickers, width, height)))
    }
}
