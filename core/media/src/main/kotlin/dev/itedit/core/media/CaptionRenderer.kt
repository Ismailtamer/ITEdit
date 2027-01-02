package dev.itedit.core.media

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.LyricStackMath
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.TextFxMath
import dev.itedit.core.project.TextReveal
import dev.itedit.core.project.TextSparkle
import dev.itedit.core.project.WordAnimation
import dev.itedit.core.project.WordEmphasisMath
import dev.itedit.core.project.WordFrame
import dev.itedit.core.project.WordTiming
import kotlin.math.max

/**
 * Draws a styled caption at one moment onto a frame-sized canvas: the editor preview, the style thumbnails and the
 * export burn-in all use it, so they match.
 *
 * Arabic-safe by design: a line is laid out once (shaping, bidi and line breaks by [StaticLayout]), then each word
 * is drawn whole with its own run direction, so letter joins, lam-alef and diacritics are never cut. Wipes (karaoke,
 * typewriter) clip the word in its reading direction, right to left for Arabic. Not thread-safe: one per user.
 */
class CaptionRenderer {

    private data class Key(val text: String, val size: Float, val width: Int, val typeface: Typeface?, val type: List<Any>)

    private val layouts = LinkedHashMap<Key, StaticLayout>(8, 0.75f, true)
    private val path = Path()
    private val rect = RectF()

    /** Draws [cue] as it looks at [timeUs] (timeline time) with [style]; [typeface] null = system bold. */
    fun draw(canvas: Canvas, width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle, timeUs: Long, typeface: Typeface?) {
        val style = cue.look?.applyTo(trackStyle) ?: trackStyle
        val text = displayed(cue.text, style)
        val groups = WordAnimation.groups(text, cue.words, style.wordsOnScreen)
        if (groups.isEmpty()) return
        val g = WordAnimation.activeGroup(groups, cue.words, timeUs)
        BehindPainter.draw(canvas, width, height, style.behind, timeUs) {
            if (style.wordFx.hasOutro && g > 0) drawGroup(canvas, width, height, cue, text, groups[g - 1], style, timeUs, typeface)
            drawGroup(canvas, width, height, cue, text, groups[g], style, timeUs, typeface)
        }
    }

    /** Pixel box of the caption block (unrotated) that [draw] paints at [timeUs], for the preview's handles; null when nothing shows. */
    fun bounds(width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle, timeUs: Long, typeface: Typeface?): RectF? {
        val style = cue.look?.applyTo(trackStyle) ?: trackStyle
        val text = displayed(cue.text, style)
        val groups = WordAnimation.groups(text, cue.words, style.wordsOnScreen)
        if (groups.isEmpty()) return null
        val group = groups[WordAnimation.activeGroup(groups, cue.words, timeUs)]
        val shown = text.substring(cue.words[group.first].start, cue.words[group.last].end)
        val p = cue.placement
        val size = style.sizeFraction * (p?.scale ?: 1f) * height
        val maxWidth = (width * 0.9f).toInt().coerceAtLeast(1)
        val layout = layout(shown, size, maxWidth, typeface, style)
        val top = (((p?.y ?: style.positionY) * height) - layout.height / 2f).coerceIn(0f, (height - layout.height).toFloat().coerceAtLeast(0f))
        val left = (width - maxWidth) / 2f + ((p?.x ?: 0.5f) - 0.5f) * width
        var l = Float.MAX_VALUE
        var r = 0f
        for (i in 0 until layout.lineCount) { l = minOf(l, layout.getLineLeft(i)); r = maxOf(r, layout.getLineRight(i)) }
        val pad = size * 0.3f
        val box = RectF(left + l - pad, top - pad * 0.3f, left + r + pad, top + layout.height + pad * 0.3f)
        if (p == null || p.rotation == 0f) return box
        // Rotated: the box that encloses the turned caption, so the handles stay around it.
        val a = Math.toRadians(p.rotation.toDouble())
        val cos = kotlin.math.abs(kotlin.math.cos(a)).toFloat()
        val sin = kotlin.math.abs(kotlin.math.sin(a)).toFloat()
        val hw = (box.width() * cos + box.height() * sin) / 2f
        val hh = (box.width() * sin + box.height() * cos) / 2f
        return RectF(box.centerX() - hw, box.centerY() - hh, box.centerX() + hw, box.centerY() + hh)
    }

    /** Changes whenever [draw] would draw something different; lets the export reuse its last bitmap. */
    fun signature(cue: CaptionWords.Cue, style: SubtitleStyle, timeUs: Long): Any {
        val groups = WordAnimation.groups(cue.text, cue.words, style.wordsOnScreen)
        val g = WordAnimation.activeGroup(groups, cue.words, timeUs)
        val fxClock = if (style.fx?.isOn == true) timeUs else 0L
        val behindClock = if (style.behind != null) timeUs / 33_333 else 0L
        return listOf(cue, g, fxClock, behindClock) + cue.words.indices.map { WordAnimation.frame(style.wordFx, cue.words, it, timeUs, cue.endUs, style.fxSpeed, style.fxStrength, style.fxDirection) }
    }

    /** Upper-cases Latin text only when that keeps every char offset (so word ranges still line up). */
    private fun displayed(text: String, style: SubtitleStyle): String =
        if (!style.uppercase) text else text.uppercase().takeIf { it.length == text.length } ?: text

    private fun drawGroup(
        canvas: Canvas, w: Int, h: Int, cue: CaptionWords.Cue, fullText: String, group: IntRange,
        style: SubtitleStyle, timeUs: Long, typeface: Typeface?,
    ) {
        val frames = group.map { WordAnimation.frame(style.wordFx, cue.words, it, timeUs, cue.endUs, style.fxSpeed, style.fxStrength, style.fxDirection) }
        if (frames.none { it.visible }) return
        // Group text, with kashida inserted into stretched words; word ranges re-based onto it.
        val sb = StringBuilder()
        val ranges = ArrayList<IntRange>(group.count())
        var prevEnd = -1
        // Lyric layout: the hero word sits alone on its line, so a line break goes before and after it.
        val stack = style.stack
        val hero = if (stack == null) -1 else LyricStackMath.hero(group.map { fullText.substring(cue.words[it].start, cue.words[it].end) }, style.emphasis?.takeIf { it.isOn })
        group.forEachIndexed { k, i ->
            val word = cue.words[i]
            if (prevEnd >= 0) { if (hero >= 0 && (k == hero || k == hero + 1)) sb.append('\n') else sb.append(fullText, prevEnd, word.start) }
            val raw = fullText.substring(word.start, word.end)
            val shown = ArabicText.stretch(raw, frames[k].kashida)
            val s = sb.length
            sb.append(shown)
            ranges += s until sb.length
            prevEnd = word.end
        }
        val text = sb.toString()
        val p = cue.placement
        val size = style.sizeFraction * (p?.scale ?: 1f) * h
        val maxWidth = (w * 0.9f).toInt().coerceAtLeast(1)
        val layout = layout(text, size, maxWidth, typeface, style)
        val top = (((p?.y ?: style.positionY) * h) - layout.height / 2f).coerceIn(0f, (h - layout.height).toFloat().coerceAtLeast(0f))
        val shiftX = ((p?.x ?: 0.5f) - 0.5f) * w
        val save = canvas.save()
        canvas.translate((w - maxWidth) / 2f + shiftX, top)
        if (p != null && p.rotation != 0f) canvas.rotate(p.rotation, maxWidth / 2f, layout.height / 2f)
        // Special effects (shared with title text): times run from the first word of this group on screen.
        val fx = style.fx?.takeIf { it.isOn }
        val groupStart = maxOf(cue.startUs, cue.words[group.first].startUs)
        val groupEnd = if (group.last == cue.words.lastIndex) cue.endUs else cue.words[group.last].endUs
        val groupUs = (groupEnd - groupStart).coerceAtLeast(1)
        val local = (timeUs - groupStart).coerceAtLeast(0)
        if (fx != null) {
            val cam = TextFxMath.cameraScale(fx, local, groupUs)
            if (cam != 1f) canvas.scale(cam, cam, maxWidth / 2f, layout.height / 2f)
        }
        val lines = if (fx != null) textLines(layout, layout.paint, text) else emptyList()
        val outline = Path().also { o -> lines.forEach { o.addPath(it) } }
        if (fx?.sparkle == TextSparkle.PULSE) drawPulse(canvas, outline, fx, local / 1e6f, size)

        style.boxColor?.let { box ->
            val a = frames.maxOf { it.alpha.coerceIn(0f, 1f) * (if (it.visible) 1f else 0f) }
            val padX = size * style.boxPadX
            val padY = size * style.boxPadY
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(box, a) }
            for (line in 0 until layout.lineCount) {
                rect.set(layout.getLineLeft(line) - padX, layout.getLineTop(line) - padY, layout.getLineRight(line) + padX, layout.getLineBottom(line) + padY)
                val r = (size * style.boxRadius).coerceAtMost(rect.height() / 2f)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
        val reveal = fx?.takeIf { it.reveal != TextReveal.NONE }
        val prog = if (reveal != null) TextFxMath.revealProgress(reveal, local, groupUs) else 1f
        val writing = reveal?.reveal == TextReveal.WRITE && prog < 1f
        val fillA = if (writing) 1f else TextFxMath.fillAlpha(prog)
        fun words() {
            if (fillA > 0f) {
                val inner = if (prog < 1f) canvas.saveLayerAlpha(null, (fillA * 255).toInt()) else -1
                val heroLine = if (hero >= 0) layout.getLineForOffset(ranges[hero].first) else -1
                ranges.forEachIndexed { k, r ->
                    if (!frames[k].visible) return@forEachIndexed
                    val look = if (stack == null || hero < 0) null else when {
                        k == hero -> stack.big.coerceIn(1f, 3f) to 0f
                        else -> {
                            val above = layout.getLineForOffset(r.first) < heroLine
                            stack.small.coerceIn(0.3f, 1f) to LyricStackMath.pushLines(stack, above) * (layout.getLineBottom(heroLine) - layout.getLineTop(heroLine))
                        }
                    }
                    drawWord(canvas, layout, text, r, frames[k], style, size, h, group.first + k, look?.first ?: 1f, look?.second ?: 0f)
                }
                if (inner >= 0) canvas.restoreToCount(inner)
            }
        }
        if (fx == null) words() else {
            outline.computeBounds(rect, true)
            val pad = size * 0.5f
            val box = RectF(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad)
            val kinetic = fx.kinetic.takeIf { it.isOn }
            fun shown() { if (writing) drawWrite(canvas, lines, fx, prog, size, layout.isRtlCharAt(0), "$text|${layout.paint.typeface?.hashCode()}|${layout.paint.textSize}|${layout.width}", box) { words() } else words() }
            val starts = group.map { (cue.words[it].startUs - groupStart).coerceAtLeast(0) }
            if (fx.echo.isOn) drawEcho(canvas, outline, fx.echo, style.color, local, groupUs, size, box)
            drawDepth(canvas, fx.depth, local / 1e6f, box, size) {
                drawLit(canvas, fx, TextFxMath.lightProgress(fx, local, groupUs), box, layout.isRtlCharAt(0), size, outline) {
                    if (kinetic != null) drawKinetic(canvas, layout, text, kinetic, local, groupUs, size, ranges, starts) { shown() } else shown()
                }
            }
            if (reveal != null && prog < 1f) drawTrace(canvas, lines, reveal, prog, style.color, size, layout.isRtlCharAt(0))
            if (fx.penGlow > 0f) drawPenGlow(canvas, lines, fx, local.toFloat() / TextFxMath.revealDurationUs(fx.revealSpeed, groupUs), size, layout.isRtlCharAt(0), "$text|${layout.paint.typeface?.hashCode()}|${layout.paint.textSize}|${layout.width}", box)
            if (fx.sparkle.overlay) {
                outline.computeBounds(rect, true)
                drawLightOverlay(canvas, outline, fx, local / 1e6f, rect.width(), rect.height(), size, rect.left, rect.top)
            }
        }
        canvas.restoreToCount(save)
    }

    private fun layout(text: String, size: Float, width: Int, typeface: Typeface?, style: SubtitleStyle): StaticLayout {
        // Letter spacing would break Arabic joins, so Arabic text ignores it.
        val spacing = if (ArabicText.hasArabic(text)) 0f else style.letterSpacing
        val key = Key(text, size, width, typeface, listOf(style.bold, style.italic, style.underline, spacing, style.lineSpacing))
        layouts[key]?.let { return it }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface ?: Typeface.DEFAULT_BOLD
            textSize = size
            letterSpacing = spacing
            isFakeBoldText = style.bold
            textSkewX = if (style.italic) -0.22f else 0f
            isUnderlineText = style.underline
        }
        val built = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, style.lineSpacing.coerceIn(0.5f, 3f))
            .build()
        layouts[key] = built
        if (layouts.size > 12) layouts.remove(layouts.keys.first())
        return built
    }

    private fun drawWord(
        canvas: Canvas, layout: StaticLayout, text: String, r: IntRange, f: WordFrame,
        style: SubtitleStyle, size: Float, h: Int, index: Int, stackScale: Float = 1f, stackDy: Float = 0f,
    ) {
        val start = r.first
        val end = r.last + 1
        val line = layout.getLineForOffset(start)
        path.reset()
        layout.getSelectionPath(start, end, path)
        path.computeBounds(rect, true)
        val left = rect.left
        val wordW = rect.width()
        val lineTop = layout.getLineTop(line).toFloat()
        val lineBottom = layout.getLineBottom(line).toFloat()
        val baseline = layout.getLineBaseline(line).toFloat()
        val rtl = layout.isRtlCharAt(start)
        val cx = left + wordW / 2
        val cy = (lineTop + lineBottom) / 2
        val alpha = f.alpha.coerceIn(0f, 1f)
        val emphasis = style.emphasis?.takeIf { it.isOn }
        val wordText = text.substring(start, end)
        val key = emphasis != null && WordEmphasisMath.isKeyword(emphasis, wordText)
        val emoji = emphasis?.let { WordEmphasisMath.emojiFor(it, wordText) }

        val save = canvas.save()
        canvas.translate(f.dx * size, f.dy * size + stackDy)
        canvas.rotate(f.rotation, cx, cy)
        canvas.scale(f.scale, f.scale, cx, cy)
        if (stackScale != 1f) canvas.scale(stackScale, stackScale, cx, cy)
        if (key) canvas.scale(emphasis!!.scale.coerceIn(1f, 1.6f), emphasis.scale.coerceIn(1f, 1.6f), cx, cy)

        if (f.box > 0f) {
            val pad = size * 0.16f
            rect.set(left - pad, lineTop + size * 0.02f, left + wordW + pad, lineBottom - size * 0.02f)
            canvas.drawRoundRect(rect, pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(style.highlightColor, alpha * f.box) })
        }
        if (f.reveal < 1f) clipFraction(canvas, left, wordW, lineTop - size, lineBottom + size, f.reveal, rtl)

        val base = TextPaint(layout.paint)
        val blurR = f.blur * size
        fun run(p: Paint, dx: Float = 0f, dy: Float = 0f) =
            canvas.drawTextRun(text, start, end, start, end, left + dx, baseline + dy, rtl, p)

        // Cloud puffs: soft offset copies that spread as the word dissolves.
        if (blurR > 0.5f && style.wordFx.hasOutro) {
            val puff = TextPaint(base).apply {
                color = withAlpha(style.glowColor ?: style.color, alpha * 0.35f)
                maskFilter = BlurMaskFilter(blurR * 1.6f, BlurMaskFilter.Blur.NORMAL)
            }
            val s = (index * 37 % 7 - 3) / 3f
            run(puff, -blurR * (0.6f + 0.2f * s), -blurR * 0.3f)
            run(puff, blurR * (0.6f - 0.2f * s), -blurR * 0.5f)
            run(puff, 0f, -blurR * 0.9f)
        }
        val glowColor = style.glowColor ?: if (f.glow > 0f) style.highlightColor else null
        if (glowColor != null) {
            val glow = TextPaint(base).apply {
                color = withAlpha(glowColor, alpha * (0.7f + 0.3f * f.glow))
                maskFilter = BlurMaskFilter(size * (0.16f + 0.14f * f.glow) + blurR, BlurMaskFilter.Blur.NORMAL)
            }
            run(glow)
            run(glow)
        }
        val blur = if (blurR > 0.5f) BlurMaskFilter(blurR, BlurMaskFilter.Blur.NORMAL) else null
        if (style.outlineFraction > 0f) {
            run(TextPaint(base).apply {
                color = withAlpha(style.outlineColor, alpha)
                this.style = Paint.Style.STROKE
                strokeWidth = style.outlineFraction * h * 2
                strokeJoin = Paint.Join.ROUND
                maskFilter = blur
            })
        }
        val top = mix(if (key) emphasis!!.color else style.color, style.highlightColor, f.highlight)
        val fill = TextPaint(base).apply {
            color = withAlpha(top, alpha)
            maskFilter = blur
            if (style.shadow) setShadowLayer((size * style.shadowBlur).coerceAtLeast(0.5f), size * style.shadowDx, size * style.shadowDy, withAlpha(style.shadowColor, alpha))
            style.gradientColor?.let { bottom ->
                shader = LinearGradient(0f, lineTop, 0f, lineBottom, withAlpha(top, alpha), withAlpha(mix(bottom, style.highlightColor, f.highlight), alpha), Shader.TileMode.CLAMP)
            }
        }
        run(fill)
        if (emoji != null) {
            // Colour emoji come from the system font, so they ignore the caption typeface.
            val a255 = (alpha * 255).toInt()
            val e = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 0.9f; textAlign = Paint.Align.CENTER; this.alpha = a255 }
            canvas.drawText(emoji, cx, lineTop - size * 0.05f, e)
        }
        if (f.fill > 0f) {
            clipFraction(canvas, left, wordW, lineTop - size, lineBottom + size, f.fill, rtl)
            run(TextPaint(base).apply { color = withAlpha(style.highlightColor, alpha); maskFilter = blur })
        }
        canvas.restoreToCount(save)
    }

    /** Clips to the first [fraction] of a word in reading direction. */
    private fun clipFraction(canvas: Canvas, left: Float, width: Float, top: Float, bottom: Float, fraction: Float, rtl: Boolean) {
        val pad = width * 0.08f
        val total = width + 2 * pad
        val cut = total * fraction.coerceIn(0f, 1f)
        if (rtl) canvas.clipRect(left + width + pad - cut, top, left + width + pad, bottom)
        else canvas.clipRect(left - pad, top, left - pad + cut, bottom)
    }

    private companion object {
        fun withAlpha(argb: Int, a: Float): Int {
            val base = (argb ushr 24) and 0xFF
            return (max(0, (base * a.coerceIn(0f, 1f)).toInt()) shl 24) or (argb and 0x00FFFFFF)
        }

        fun mix(from: Int, to: Int, t: Float): Int {
            if (t <= 0f) return from
            if (t >= 1f) return to
            fun ch(shift: Int) = ((from ushr shift and 0xFF) + ((to ushr shift and 0xFF) - (from ushr shift and 0xFF)) * t).toInt() shl shift
            return ch(24) or ch(16) or ch(8) or ch(0)
        }
    }
}
