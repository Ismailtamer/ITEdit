package dev.itedit.core.media

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextPaint
import dev.itedit.core.project.Echo
import dev.itedit.core.project.EchoMath
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.TextFxMath
import dev.itedit.core.project.TextReveal
import dev.itedit.core.project.TextSparkle
import kotlin.math.max
import kotlin.math.min

// Painting of [TextFx] (stroke trace, glitter, shimmer, glow pulse) shared by title and caption rendering.

/** Outline of each line of [layout] in layout coordinates (for trace, glitter clipping and shimmer). */
internal fun textLines(layout: StaticLayout, paint: TextPaint, text: String): List<Path> = (0 until layout.lineCount).mapNotNull { i ->
    val run = text.substring(layout.getLineStart(i), layout.getLineEnd(i).coerceAtMost(text.length)).trimEnd('\n')
    if (run.isEmpty()) return@mapNotNull null
    // Whole runs are shaped together, so joined Arabic letters keep their forms.
    val raw = Path().also { paint.getTextPath(run, 0, run.length, layout.getLineLeft(i), layout.getLineBaseline(i).toFloat(), it) }
    // Neighbouring letters of joined scripts overlap; merging them into one outline keeps lines from crossing inside letters.
    Path().also { merged -> if (!merged.op(raw, raw, Path.Op.UNION)) merged.set(raw) }
}

/** Whether the first letter with a direction reads right to left (Arabic, Hebrew). */
internal fun textRtl(text: String): Boolean {
    for (c in text) when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        else -> {}
    }
    return false
}

/** Splits [path] into its closed outlines (one per letter shape or hole). */
internal fun contours(path: Path): List<Path> {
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
internal fun drawTrace(canvas: Canvas, lines: List<Path>, fx: TextFx, p: Float, textColor: Int, size: Float, rtl: Boolean) {
    if (fx.reveal == TextReveal.WRITE) return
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

/**
 * Calligraphy write-on, with no pen or tool: [content] is shown only where a wide brush has passed along the centre
 * line of each letter ([penStrokes]), one stroke after another at constant speed, line by line in reading order (right
 * to left for Arabic), so the strokes seem to grow and form the letters and then the words. The bowls fill in at the
 * very end. A clip of the shaped text, so the exact letter shapes and Arabic joins stay. */
internal fun drawWrite(canvas: Canvas, lines: List<Path>, fx: TextFx, p: Float, size: Float, rtl: Boolean, key: String, bounds: RectF, content: () -> Unit) {
    if (p >= 1f) { content(); return }
    val strokes = penStrokes(key, lines, size, rtl)
    val outer = canvas.saveLayer(bounds, null)
    content()
    val keep = canvas.saveLayer(bounds, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
    val fillA = TextFxMath.writeFill(p)
    if (fillA > 0f) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.BLACK; alpha = (fillA * 255).toInt() }
        for (line in lines) canvas.drawPath(line, fill)
    }
    val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (fx.traceWidth * size).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }
    // One pen at constant speed along every stroke in turn; the writing is done at 85 %, the rest fills the bowls.
    val measures = strokes.map { PathMeasure(it, false) }
    val total = measures.sumOf { it.length.toDouble() }.toFloat()
    var left = total * TextFxMath.writeStrokeProgress(p)
    val part = Path()
    for ((i, m) in measures.withIndex()) {
        if (left <= 0f) break
        val len = m.length
        if (left >= len) canvas.drawPath(strokes[i], brush) else {
            part.rewind()
            m.getSegment(0f, left, part, true)
            canvas.drawPath(part, brush)
        }
        left -= len
    }
    canvas.restoreToCount(keep)
    canvas.restoreToCount(outer)
}

/**
 * Light of the calligraphy pen ([TextFx.penGlow]): a soft halo around the letters wherever the pen has been, and a
 * bright tip at the pen's place. No pen or hand is drawn, only light. [t] is time / reveal duration, not clamped, so the
 * halo settles to a steady glow after the writing is done.
 */
internal fun drawPenGlow(canvas: Canvas, lines: List<Path>, fx: TextFx, t: Float, size: Float, rtl: Boolean, key: String, bounds: RectF) {
    if (fx.penGlow <= 0f || fx.reveal != TextReveal.WRITE) return
    val color = fx.traceColor ?: 0xFFFFD166.toInt()
    val level = TextFxMath.penGlowLevel(t) * fx.penGlow
    val sp = TextFxMath.writeStrokeProgress(t)
    val strokes = penStrokes(key, lines, size, rtl)
    val measures = strokes.map { PathMeasure(it, false) }
    val total = measures.sumOf { it.length.toDouble() }.toFloat()
    val outline = Path().also { o -> lines.forEach { o.addPath(it) } }
    val layer = canvas.saveLayer(bounds, null)
    glow(canvas, outline, color, size * 0.12f, level.coerceAtMost(1f))
    if (sp < 1f) {
        // Keep the halo only where the pen has been.
        val keep = canvas.saveLayer(bounds, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = (fx.traceWidth * size * 2.5f).coerceAtLeast(2f)
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = Color.BLACK
        }
        var left = total * sp
        val part = Path()
        for ((i, m) in measures.withIndex()) {
            if (left <= 0f) break
            if (left >= m.length) canvas.drawPath(strokes[i], brush) else { part.rewind(); m.getSegment(0f, left, part, true); canvas.drawPath(part, brush) }
            left -= m.length
        }
        canvas.restoreToCount(keep)
    }
    canvas.restoreToCount(layer)
    val tip = TextFxMath.penTipLevel(sp) * fx.penGlow.coerceAtMost(1.5f)
    if (tip > 0f && total > 0f) {
        var left = total * sp
        val pos = FloatArray(2)
        for (m in measures) {
            if (left <= m.length) { if (m.getPosTan(left, pos, null)) {
                val r = size * 0.16f
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.RadialGradient(pos[0], pos[1], r, intArrayOf(Color.WHITE, (color and 0x00FFFFFF) or 0x99000000.toInt(), color and 0x00FFFFFF), floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
                    alpha = (tip.coerceAtMost(1f) * 255).toInt()
                }
                canvas.drawCircle(pos[0], pos[1], r, paint)
            }; break }
            left -= m.length
        }
    }
}

/** Ghost echo: a big, soft, see-through copy of [outline] in [color] behind the text, centred on [bounds]. */
internal fun drawEcho(canvas: Canvas, outline: Path, e: Echo, color: Int, localUs: Long, clipUs: Long, size: Float, bounds: RectF) {
    val a = EchoMath.alpha(e, localUs, clipUs)
    if (a <= 0.003f) return
    val s = EchoMath.scale(e, localUs, clipUs)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = (color and 0x00FFFFFF) or (((Color.alpha(color) / 255f) * a * 255f).toInt().coerceIn(0, 255) shl 24)
        if (e.blur > 0f) maskFilter = BlurMaskFilter((e.blur * size).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }
    val save = canvas.save()
    canvas.translate(e.dx * bounds.width(), e.dy * bounds.height())
    canvas.scale(s, s, bounds.centerX(), bounds.centerY())
    canvas.drawPath(outline, paint)
    canvas.restoreToCount(save)
}

/** Soft light in [color] around the letters of [path]; [a] 0..1 scales its brightness. */
private fun glow(canvas: Canvas, path: Path, color: Int, radius: Float, a: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = (color and 0x00FFFFFF) or ((Color.alpha(color) * a.coerceIn(0f, 1f)).toInt() shl 24)
        maskFilter = BlurMaskFilter(radius.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawPath(path, paint)
    canvas.drawPath(path, paint)
}

private fun smooth(x: Float) = x * x * (3f - 2f * x)

/**
 * Light that reveals the letters ([TextSparkle.EMERGE], [SCAN], [BLOOM]): [content] draws the letters and this
 * shows them as the light passes ([lp] 0..1). Emerge and scan sweep along the reading direction (right to left for
 * Arabic) with a bright edge on the letters being revealed; bloom fades the letters in out of an overexposed glow.
 * With anything else, or once the light has passed, it just draws [content].
 */
internal fun drawLit(canvas: Canvas, fx: TextFx, lp: Float, bounds: RectF, rtl: Boolean, size: Float, outline: Path, content: () -> Unit) {
    if (!fx.sparkle.reveals || lp >= 1f) { content(); return }
    val color = fx.sparkleColor
    val amount = fx.sparkleAmount.coerceIn(0.2f, 2f)
    if (fx.sparkle == TextSparkle.BLOOM) {
        val k = smooth(lp)
        glow(canvas, outline, color, size * (0.15f + 0.9f * (1f - k)) * amount, (1f - k) * min(1f, amount))
        val inner = canvas.saveLayerAlpha(bounds, (k * 255).toInt())
        content()
        canvas.restoreToCount(inner)
        return
    }
    val scan = fx.sparkle == TextSparkle.SCAN
    val soft = if (scan) 0.03f else 0.22f
    val front = -soft + (1f + 2f * soft) * lp
    val w = bounds.width()
    fun x(u: Float) = if (rtl) bounds.right - u * w else bounds.left + u * w
    val layer = canvas.saveLayer(bounds, null)
    content()
    val mask = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(x(front - soft), 0f, x(front), 0f, 0xFFFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
    }
    canvas.drawRect(bounds, mask)
    canvas.restoreToCount(layer)
    // The letters being revealed glow where the light is.
    val a = x(front - soft * 1.5f)
    val b = x(front + 0.03f)
    canvas.save()
    canvas.clipRect(min(a, b), bounds.top, max(a, b), bounds.bottom)
    glow(canvas, outline, color, size * 0.3f * amount, min(1f, 0.55f * amount))
    canvas.restore()
    if (scan) {
        val beam = x(front)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            maskFilter = BlurMaskFilter(size * 0.14f * amount, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRect(beam - size * 0.03f, bounds.top, beam + size * 0.03f, bounds.bottom, paint)
        canvas.drawRect(beam - size * 0.012f, bounds.top, beam + size * 0.012f, bounds.bottom, Paint().apply { this.color = Color.WHITE })
    }
}

/**
 * Light over finished letters: a shine band sweeping across them ([TextSparkle.SHIMMER], and the retired glitter),
 * or comets of light racing along the letter outlines ([TextSparkle.EDGE]). Position is in the canvas space of
 * [textPath]; ([ox], [oy], [w], [h]) is the box of the text.
 */
internal fun drawLightOverlay(canvas: Canvas, textPath: Path, fx: TextFx, t: Float, w: Float, h: Float, size: Float, ox: Float = 0f, oy: Float = 0f) {
    val color = fx.sparkleColor
    val amount = fx.sparkleAmount.coerceIn(0.2f, 2f)
    if (fx.sparkle == TextSparkle.EDGE) {
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = size * 0.03f; this.color = Color.WHITE
        }
        val halo = Paint(core).apply {
            strokeWidth = size * 0.07f * amount; this.color = color
            maskFilter = BlurMaskFilter(size * 0.1f * amount, BlurMaskFilter.Blur.NORMAL)
        }
        val part = Path()
        for ((i, piece) in contours(textPath).withIndex()) {
            val m = PathMeasure(piece, true)
            val len = m.length
            if (len <= 1f) continue
            val seg = maxOf(len * 0.18f, size * 1.2f).coerceAtMost(len * 0.6f)
            val head = TextFxMath.edgePhase(t, fx.sparkleSpeed, i) * len
            part.rewind()
            if (head - seg >= 0f) m.getSegment(head - seg, head, part, true)
            else { m.getSegment(len + head - seg, len, part, true); m.getSegment(0f, head, part, true) }
            canvas.drawPath(part, halo)
            canvas.drawPath(part, core)
        }
        return
    }
    val x = ox + TextFxMath.shimmerPos(t, fx.sparkleSpeed) * w
    val band = size * 1.2f
    val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(x - band, 0f, x + band, 0f, intArrayOf(0x00FFFFFF and color, color, 0x00FFFFFF and color), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        alpha = (180 * amount.coerceAtMost(1.5f)).toInt().coerceIn(0, 255)
    }
    canvas.save()
    canvas.clipPath(textPath)
    canvas.drawRect(x - band, oy - size, x + band, oy + h + size, shine)
    canvas.restore()
}

/** A soft colored glow breathing behind the letters of [textPath] (glow pulse), for text that is drawn glyph by glyph. */
internal fun drawPulse(canvas: Canvas, textPath: Path, fx: TextFx, t: Float, size: Float) {
    val k = TextFxMath.pulse(t, fx.sparkleSpeed)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fx.sparkleColor
        alpha = (255 * (0.35f + 0.65f * k) * fx.sparkleAmount.coerceIn(0.2f, 1.5f)).toInt().coerceIn(0, 255) * Color.alpha(fx.sparkleColor) / 255
        maskFilter = BlurMaskFilter(size * 0.22f * (0.6f + 0.8f * k), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawPath(textPath, paint)
    canvas.drawPath(textPath, paint)
}
