package dev.itedit.core.media

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextPaint
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.TextFxMath
import dev.itedit.core.project.TextReveal
import dev.itedit.core.project.TextSparkle
import kotlin.math.min

// Painting of [TextFx] (stroke trace, glitter, shimmer, glow pulse) shared by title and caption rendering.

/** Outline of each line of [layout] in layout coordinates (for trace, glitter clipping and shimmer). */
internal fun textLines(layout: StaticLayout, paint: TextPaint, text: String): List<Path> = (0 until layout.lineCount).mapNotNull { i ->
    val run = text.substring(layout.getLineStart(i), layout.getLineEnd(i).coerceAtMost(text.length)).trimEnd('\n')
    if (run.isEmpty()) return@mapNotNull null
    // Whole runs are shaped together, so joined Arabic letters keep their forms.
    Path().also { paint.getTextPath(run, 0, run.length, layout.getLineLeft(i), layout.getLineBaseline(i).toFloat(), it) }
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
internal fun drawSparkle(canvas: Canvas, textPath: Path, fx: TextFx, t: Float, w: Float, h: Float, size: Float, ox: Float = 0f, oy: Float = 0f) {
    val color = fx.sparkleColor
    if (fx.sparkle == TextSparkle.SHIMMER) {
        val x = ox + TextFxMath.shimmerPos(t, fx.sparkleSpeed) * w
        val band = size * 1.2f
        val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(x - band, 0f, x + band, 0f, intArrayOf(0x00FFFFFF and color, color, 0x00FFFFFF and color), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            alpha = (180 * fx.sparkleAmount.coerceIn(0.2f, 1.5f)).toInt().coerceIn(0, 255)
        }
        canvas.save()
        canvas.clipPath(textPath)
        canvas.drawRect(x - band, oy - size, x + band, oy + h + size, shine)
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
        canvas.translate(ox + s.u * w, oy + s.v * h)
        paint.alpha = (255 * min(1f, k * 1.4f)).toInt()
        canvas.drawPath(star, paint)
        canvas.restore()
    }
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
