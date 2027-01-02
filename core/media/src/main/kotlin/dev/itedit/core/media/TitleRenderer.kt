package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
            val behind = layer.style.behind
            if (BehindPainter.isShaped(behind) && layer.style.viz == null && layer.style.particles == null && logo == null && sticker == null) {
                val alpha = (layer.props.opacity.at(layer.sourceAt(timeUs)) * layer.style.opacity).coerceIn(0f, 1f)
                if (alpha > 0f) {
                    val save = canvas.saveLayerAlpha(null, (alpha * 255).toInt())
                    BehindPainter.drawShaped(canvas, width, height, behind!!, timeUs, layer.style, fonts(layer.style.fontKey))
                    canvas.restoreToCount(save)
                }
                continue
            }
            if (layer.style.splitsBehind && layer.style.viz == null && layer.style.particles == null && logo == null && sticker == null) {
                // Some parts go behind the object, the rest stays in front of it.
                BehindPainter.draw(canvas, width, height, behind, timeUs) { drawOne(canvas, width, height, layer, timeUs, fonts(layer.style.fontKey), fonts, Part.BEHIND) }
                drawOne(canvas, width, height, layer, timeUs, fonts(layer.style.fontKey), fonts, Part.FRONT)
                continue
            }
            BehindPainter.draw(canvas, width, height, behind, timeUs) {
                when {
                    layer.style.viz != null -> drawViz(canvas, width, height, layer, timeUs)
                    layer.style.particles != null -> drawParticles(canvas, width, height, layer, timeUs)
                    logo != null -> drawLogo(canvas, width, height, layer, timeUs, logos(logo))
                    sticker != null -> drawLogo(canvas, width, height, layer, timeUs, stickers?.frame(sticker, timeUs - layer.startUs))
                    else -> drawOne(canvas, width, height, layer, timeUs, fonts(layer.style.fontKey))
                }
            }
        }
    }

    /** A particle layer: dots drifting over the whole frame, in the layer colour, fading with the layer's in/out animation. */
    private fun drawParticles(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long) {
        val style = layer.style
        val particles = style.particles ?: return
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val alpha = (layer.props.opacity.at(layer.sourceAt(timeUs)) * anim.alpha * style.opacity).coerceIn(0f, 1f)
        if (alpha <= 0f) return
        ParticlePainter.draw(canvas, w, h, particles, style.color, timeUs - layer.startUs, alpha)
    }

    /** An audio visualizer layer: the spectrum of its audio at this moment, [TitleStyle.sizeFraction] tall. */
    private fun drawViz(canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long) {
        val style = layer.style
        val viz = style.viz ?: return
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha * style.opacity * (if (style.isHint) 0.4f else 1f)).coerceIn(0f, 1f)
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
            if (l.style.sticker?.let(ElementCatalog::isAnimated) == true || l.style.viz != null || l.style.particles != null) (timeUs - l.startUs) / 33_333 else 0L,
            // Special effects move every frame.
            if (l.style.fx?.isAnimated == true) timeUs - l.startUs else 0L,
            // The hidden part follows the object frame by frame.
            if (l.style.behind != null) timeUs / 33_333 else 0L,
            // New analysis data changes what a visualizer draws.
            if (l.style.viz != null && SpectrumStore.track(l.style.viz!!.sourceKey) != null) 1 else 0,
        )
    }

    /** Half width and half height in pixels of [layer]'s box before its scale (text box, or a square for pictures). */
    fun halfExtents(w: Int, h: Int, layer: TitleLayer, typeface: Typeface?): Pair<Float, Float> {
        val style = layer.style
        val size = style.sizeFraction * h
        // A frame or line spans the picture, so a tap never selects it there (pick it on the timeline).
        val overlay = style.shownText.isBlank() && style.blocks.isNotEmpty() && style.blocks.all { it.shape == TitleShape.FRAME || it.shape == TitleShape.LINE }
        var halfW = if (overlay) 0f else h * 0.12f
        var halfH = if (overlay) 0f else h * 0.12f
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

    /** The box that encloses [layer] at [timeUs] as fractions of the frame (rotation and scale included), for alignment guides. */
    fun frameBounds(w: Int, h: Int, layer: TitleLayer, timeUs: Long, typeface: Typeface?): RectF {
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val s = props.scale.at(src).coerceAtLeast(0.01f)
        val (halfW, halfH) = halfExtents(w, h, layer, typeface)
        val a = Math.toRadians(props.rotation.at(src).toDouble())
        val cos = kotlin.math.abs(Math.cos(a)).toFloat()
        val sin = kotlin.math.abs(Math.sin(a)).toFloat()
        val hw = (halfW * cos + halfH * sin) * s / w
        val hh = (halfW * sin + halfH * cos) * s / h
        val cx = 0.5f + props.x.at(src) / 2f
        val cy = 0.5f + props.y.at(src) / 2f
        return RectF(cx - hw, cy - hh, cx + hw, cy + hh)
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

    /** Which parts of a title [drawOne] draws: all, or only those going behind / staying in front of the picked object. */
    private enum class Part { ALL, BEHIND, FRONT }

    private fun drawOne(
        canvas: Canvas, w: Int, h: Int, layer: TitleLayer, timeUs: Long, typeface: Typeface?,
        fonts: (String?) -> Typeface? = { null }, part: Part = Part.ALL,
    ) {
        val style = layer.style
        fun takes(inFront: Boolean) = part == Part.ALL || inFront == (part == Part.FRONT)
        fun blocks(above: Boolean) {
            for (b in style.blocks) if (b.aboveText == above && takes(b.inFront)) drawBlock(canvas, w, h, b, fonts(b.fontKey) ?: typeface ?: Typeface.DEFAULT_BOLD)
        }
        val anim = TitleAnimation.frame(style, timeUs - layer.startUs, layer.durationUs)
        val src = layer.sourceAt(timeUs)
        val props = layer.props
        val alpha = (props.opacity.at(src) * anim.alpha * style.opacity).coerceIn(0f, 1f)
        val full = style.shownText
        // A title may be shapes only (Elements, P3-06c): then only its layers draw.
        val hasText = full.isNotBlank() && takes(style.behind?.mainInFront == true)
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
        blocks(false)
        if (!hasText) {
            blocks(true)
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
        var writeMask: ((() -> Unit) -> Unit)? = null
        fun revealed() {
            val write = writeMask
            if (p >= 1f) letters() else if (write != null && reveal?.reveal == TextReveal.WRITE) write { letters() } else {
                val a = TextFxMath.fillAlpha(p)
                if (a > 0f) {
                    val inner = canvas.saveLayerAlpha(null, (a * 255).toInt())
                    letters()
                    canvas.restoreToCount(inner)
                }
            }
        }
        if (fx == null) revealed() else {
            // Same width as the drawn text, so ranges and outlines line up with the letters.
            val fullLayout = build(full, paint, layoutW)
            val lines = textLines(fullLayout, paint, full)
            val outline = Path().also { o -> lines.forEach { o.addPath(it) } }
            val pad = size * 0.5f
            val box = RectF(-pad, -pad, layoutW + pad, measure.height + pad)
            val kinetic = fx.kinetic.takeIf { it.isOn }
            writeMask = { c -> drawWrite(canvas, lines, fx, p, size, textRtl(full), "$full|${fullLayout.paint.typeface?.hashCode()}|${fullLayout.paint.textSize}|$layoutW", box, c) }
            if (fx.echo.isOn) drawEcho(canvas, outline, fx.echo, style.color, local, layer.durationUs, size, box)
            drawDepth(canvas, fx.depth, local / 1e6f, box, size) {
                drawLit(canvas, fx, TextFxMath.lightProgress(fx, local, layer.durationUs), box, textRtl(full), size, outline) {
                    if (kinetic != null) drawKinetic(canvas, fullLayout, full, kinetic, local, layer.durationUs, size) { revealed() } else revealed()
                }
            }
            if (reveal != null && p < 1f) drawTrace(canvas, lines, reveal, p, style.color, size, textRtl(full))
            if (fx.penGlow > 0f) drawPenGlow(canvas, lines, fx, local.toFloat() / TextFxMath.revealDurationUs(fx.revealSpeed, layer.durationUs), size, textRtl(full), "$full|${fullLayout.paint.typeface?.hashCode()}|${fullLayout.paint.textSize}|$layoutW", box)
            if (fx.sparkle.overlay) drawLightOverlay(canvas, outline, fx, local / 1e6f, layoutW.toFloat(), measure.height.toFloat(), size)
        }
        blocks(true)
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
        TitleShape.LINE -> canvas.drawRect(RectF(cx - b.extent * w / 2, cy - size / 2, cx + b.extent * w / 2, cy + size / 2), fill)
        TitleShape.FRAME -> {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = size
            val edge = b.extent * h + size / 2
            canvas.drawRect(RectF(-w / 2f + edge, -h / 2f + edge, w / 2f - edge, h / 2f - edge), fill)
        }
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
