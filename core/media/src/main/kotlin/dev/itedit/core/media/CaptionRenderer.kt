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
import dev.itedit.core.project.BilingualLayout
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.WordAnimation
import dev.itedit.core.project.WordFrame
import dev.itedit.core.project.WordTiming
import kotlin.math.max

/** One visible subtitle layer at a timestamp: [cue] is null when that track is silent at this moment. */
data class CaptionRenderLayer(
    val cue: CaptionWords.Cue?,
    val style: SubtitleStyle,
    val typeface: Typeface?,
)

/**
 * Draws a styled caption at one moment onto a frame-sized canvas: the editor preview, the style thumbnails and the
 * export burn-in all use it, so they match.
 *
 * Arabic-safe by design: a line is laid out once (shaping, bidi and line breaks by [StaticLayout]), then each word
 * is drawn whole with its own run direction, so letter joins, lam-alef and diacritics are never cut. Wipes (karaoke,
 * typewriter) clip the word in its reading direction, right to left for Arabic. Not thread-safe: one per user.
 */
class CaptionRenderer {

    private data class Key(val text: String, val size: Float, val width: Int, val typeface: Typeface?)

    private val layouts = LinkedHashMap<Key, StaticLayout>(8, 0.75f, true)
    private val path = Path()
    private val rect = RectF()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val puffPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val wipePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    /** Draws [cue] as it looks at [timeUs] (timeline time) with [trackStyle]; [typeface] null = system bold. */
    fun draw(canvas: Canvas, width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle, timeUs: Long, typeface: Typeface?) {
        drawInternal(canvas, width, height, cue, trackStyle, timeUs, typeface, overrideLayoutTop = null)
    }

    /**
     * Draws up to 2 simultaneous caption layers (Layer 0 = primary/bottom, Layer 1 = secondary/stacked or split top)
     * according to [mode]. Used identically by preview and export burn-in so they match pixel-for-pixel.
     */
    fun drawLayers(
        canvas: Canvas,
        width: Int,
        height: Int,
        layers: List<CaptionRenderLayer>,
        mode: BilingualMode,
        timeUs: Long,
    ) {
        if (layers.isEmpty()) return
        if (mode == BilingualMode.SINGLE || layers.size == 1) {
            val layer = layers.firstOrNull { it.cue != null } ?: return
            val cue = layer.cue ?: return
            drawInternal(canvas, width, height, cue, layer.style, timeUs, layer.typeface, overrideLayoutTop = null)
            return
        }
        val primary = layers[0]
        val secondary = layers[1]
        val primaryBoxTop = primary.cue?.let { cue ->
            drawInternal(canvas, width, height, cue, primary.style, timeUs, primary.typeface, overrideLayoutTop = null)
                ?: boundsInternal(width, height, cue, primary.style, timeUs, primary.typeface, overrideLayoutTop = null)?.top
        }
        val secCue = secondary.cue ?: return
        // Respect per-cue manual placement if the user dragged this specific caption.
        if (secCue.placement != null) {
            drawInternal(canvas, width, height, secCue, secondary.style, timeUs, secondary.typeface, overrideLayoutTop = null)
            return
        }
        val overrideLayoutTop = if (primaryBoxTop != null || mode == BilingualMode.SPLIT_TOP_BOTTOM) {
            val (secBoxHeight, secVPad) = measureGroupBox(width, height, secCue, secondary.style, timeUs, secondary.typeface) ?: return
            val effectiveSecStyle = secCue.look?.applyTo(secondary.style) ?: secondary.style
            val secBoxTop = BilingualLayout.resolveTopY(
                primaryBoxTopPx = primaryBoxTop ?: height.toFloat(),
                secondaryHeightPx = secBoxHeight,
                frameHeightPx = height,
                mode = mode,
                secondaryDefaultY = effectiveSecStyle.positionY,
                gapPx = height * BilingualLayout.DEFAULT_GAP_FRACTION,
            )
            secBoxTop + secVPad
        } else {
            null
        }
        drawInternal(canvas, width, height, secCue, secondary.style, timeUs, secondary.typeface, overrideLayoutTop = overrideLayoutTop)
    }

    /** Pixel box of the caption block (unrotated) that [draw] paints at [timeUs], for the preview's handles; null when nothing shows. */
    fun bounds(width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle, timeUs: Long, typeface: Typeface?): RectF? =
        boundsInternal(width, height, cue, trackStyle, timeUs, typeface, overrideLayoutTop = null)

    /** Pixel box of [layers][layerIndex] as positioned by [drawLayers] in [mode]; null when nothing shows. */
    fun boundsLayers(
        width: Int,
        height: Int,
        layers: List<CaptionRenderLayer>,
        layerIndex: Int,
        mode: BilingualMode,
        timeUs: Long,
    ): RectF? {
        val target = layers.getOrNull(layerIndex) ?: return null
        val targetCue = target.cue ?: return null
        if (layerIndex == 0 || layers.size == 1 || mode == BilingualMode.SINGLE || targetCue.placement != null) {
            return boundsInternal(width, height, targetCue, target.style, timeUs, target.typeface, overrideLayoutTop = null)
        }
        val primaryBoxTop = layers[0].cue?.let {
            boundsInternal(width, height, it, layers[0].style, timeUs, layers[0].typeface, overrideLayoutTop = null)?.top
        }
        val overrideLayoutTop = if (primaryBoxTop != null || mode == BilingualMode.SPLIT_TOP_BOTTOM) {
            val (secBoxHeight, secVPad) = measureGroupBox(width, height, targetCue, target.style, timeUs, target.typeface) ?: return null
            val effectiveSecStyle = targetCue.look?.applyTo(target.style) ?: target.style
            val secBoxTop = BilingualLayout.resolveTopY(
                primaryBoxTopPx = primaryBoxTop ?: height.toFloat(),
                secondaryHeightPx = secBoxHeight,
                frameHeightPx = height,
                mode = mode,
                secondaryDefaultY = effectiveSecStyle.positionY,
                gapPx = height * BilingualLayout.DEFAULT_GAP_FRACTION,
            )
            secBoxTop + secVPad
        } else {
            null
        }
        return boundsInternal(width, height, targetCue, target.style, timeUs, target.typeface, overrideLayoutTop = overrideLayoutTop)
    }

    /** Changes whenever [draw] would draw something different; lets the export reuse its last bitmap. */
    fun signature(cue: CaptionWords.Cue, style: SubtitleStyle, timeUs: Long): Any {
        val eff = cue.look?.applyTo(style) ?: style
        val groups = WordAnimation.groups(cue.text, cue.words, eff.wordsOnScreen)
        val g = WordAnimation.activeGroup(groups, cue.words, timeUs)
        return listOf(cue, g) + cue.words.indices.map { WordAnimation.frame(eff.wordFx, cue.words, it, timeUs, cue.endUs) }
    }

    /** Changes whenever [drawLayers] would draw something different; lets the export reuse its last bitmap. */
    fun signatureLayers(layers: List<CaptionRenderLayer>, mode: BilingualMode, timeUs: Long): Any =
        listOf(mode) + layers.map { layer -> layer.cue?.let { signature(it, layer.style, timeUs) } }

    private fun drawInternal(
        canvas: Canvas, width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle,
        timeUs: Long, typeface: Typeface?, overrideLayoutTop: Float?,
    ): Float? {
        val style = cue.look?.applyTo(trackStyle) ?: trackStyle
        val text = displayed(cue.text, style)
        val groups = WordAnimation.groups(text, cue.words, style.wordsOnScreen)
        if (groups.isEmpty()) return null
        val g = WordAnimation.activeGroup(groups, cue.words, timeUs)
        var topBox: Float? = null
        if (style.wordFx.hasOutro && g > 0) {
            drawGroup(canvas, width, height, cue, text, groups[g - 1], style, timeUs, typeface, overrideLayoutTop)?.let {
                topBox = it
            }
        }
        drawGroup(canvas, width, height, cue, text, groups[g], style, timeUs, typeface, overrideLayoutTop)?.let {
            topBox = if (topBox == null) it else minOf(topBox!!, it)
        }
        return topBox
    }

    private fun boundsInternal(
        width: Int, height: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle,
        timeUs: Long, typeface: Typeface?, overrideLayoutTop: Float?,
    ): RectF? {
        val style = cue.look?.applyTo(trackStyle) ?: trackStyle
        val text = displayed(cue.text, style)
        val groups = WordAnimation.groups(text, cue.words, style.wordsOnScreen)
        if (groups.isEmpty()) return null
        val group = groups[WordAnimation.activeGroup(groups, cue.words, timeUs)]
        val shown = text.substring(cue.words[group.first].start, cue.words[group.last].end)
        val p = cue.placement
        val size = style.sizeFraction * (p?.scale ?: 1f) * height
        val maxWidth = (width * 0.9f).toInt().coerceAtLeast(1)
        val layout = layout(shown, size, maxWidth, typeface)
        val top = overrideLayoutTop
            ?: (((p?.y ?: style.positionY) * height) - layout.height / 2f).coerceIn(0f, (height - layout.height).toFloat().coerceAtLeast(0f))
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

    /** Measures the visual height (including vertical box padding) and top padding of [cue]'s active group. */
    private fun measureGroupBox(
        w: Int, h: Int, cue: CaptionWords.Cue, trackStyle: SubtitleStyle, timeUs: Long, typeface: Typeface?,
    ): Pair<Float, Float>? {
        val style = cue.look?.applyTo(trackStyle) ?: trackStyle
        val text = displayed(cue.text, style)
        val groups = WordAnimation.groups(text, cue.words, style.wordsOnScreen)
        if (groups.isEmpty()) return null
        val group = groups[WordAnimation.activeGroup(groups, cue.words, timeUs)]
        val frames = group.map { WordAnimation.frame(style.wordFx, cue.words, it, timeUs, cue.endUs, style.fxSpeed, style.fxStrength, style.fxDirection) }
        val (groupText, _) = buildGroupText(text, cue, group, frames)
        val p = cue.placement
        val size = style.sizeFraction * (p?.scale ?: 1f) * h
        val maxWidth = (w * 0.9f).toInt().coerceAtLeast(1)
        val layout = layout(groupText, size, maxWidth, typeface)
        val vPad = size * 0.09f
        return (layout.height + 2f * vPad) to vPad
    }

    /** Upper-cases Latin text only when that keeps every char offset (so word ranges still line up). */
    private fun displayed(text: String, style: SubtitleStyle): String =
        if (!style.uppercase) text else text.uppercase(java.util.Locale.ROOT).takeIf { it.length == text.length } ?: text

    private fun buildGroupText(
        fullText: String,
        cue: CaptionWords.Cue,
        group: IntRange,
        frames: List<WordFrame>,
    ): Pair<String, List<IntRange>> {
        val sb = StringBuilder()
        val ranges = ArrayList<IntRange>(group.count())
        var prevEnd = -1
        group.forEachIndexed { k, i ->
            val word = cue.words[i]
            if (prevEnd >= 0) sb.append(fullText, prevEnd, word.start)
            val raw = fullText.substring(word.start, word.end)
            val shown = ArabicText.stretch(raw, frames[k].kashida)
            val s = sb.length
            sb.append(shown)
            ranges += s until sb.length
            prevEnd = word.end
        }
        return sb.toString() to ranges
    }

    private fun drawGroup(
        canvas: Canvas, w: Int, h: Int, cue: CaptionWords.Cue, fullText: String, group: IntRange,
        style: SubtitleStyle, timeUs: Long, typeface: Typeface?, overrideLayoutTop: Float?,
    ): Float? {
        val frames = group.map { WordAnimation.frame(style.wordFx, cue.words, it, timeUs, cue.endUs) }
        if (frames.none { it.visible }) return null
        // Group text, with kashida inserted into stretched words; word ranges re-based onto it.
        val (text, ranges) = buildGroupText(fullText, cue, group, frames)
        val p = cue.placement
        val size = style.sizeFraction * (p?.scale ?: 1f) * h
        val maxWidth = (w * 0.9f).toInt().coerceAtLeast(1)
        val layout = layout(text, size, maxWidth, typeface)
        val top = overrideLayoutTop
            ?: (((p?.y ?: style.positionY) * h) - layout.height / 2f).coerceIn(0f, (h - layout.height).toFloat().coerceAtLeast(0f))
        val shiftX = ((p?.x ?: 0.5f) - 0.5f) * w
        val save = canvas.save()
        canvas.translate((w - maxWidth) / 2f + shiftX, top)
        if (p != null && p.rotation != 0f) canvas.rotate(p.rotation, maxWidth / 2f, layout.height / 2f)

        style.boxColor?.let { box ->
            val a = frames.maxOf { it.alpha.coerceIn(0f, 1f) * (if (it.visible) 1f else 0f) }
            val pad = size * 0.3f
            boxPaint.color = withAlpha(box, a)
            for (line in 0 until layout.lineCount) {
                rect.set(layout.getLineLeft(line) - pad, layout.getLineTop(line) - pad * 0.3f, layout.getLineRight(line) + pad, layout.getLineBottom(line) + pad * 0.3f)
                canvas.drawRoundRect(rect, pad, pad, boxPaint)
            }
        }
        ranges.forEachIndexed { k, r -> if (frames[k].visible) drawWord(canvas, layout, text, r, frames[k], style, size, h, group.first + k) }
        canvas.restoreToCount(save)

        val vPad = size * 0.09f
        return if (p == null || p.rotation == 0f) {
            top - vPad
        } else {
            var l = Float.MAX_VALUE
            var r = 0f
            for (i in 0 until layout.lineCount) {
                l = minOf(l, layout.getLineLeft(i))
                r = maxOf(r, layout.getLineRight(i))
            }
            val pad = size * 0.3f
            val boxW = (r - l) + 2f * pad
            val boxH = layout.height + 2f * vPad
            val a = Math.toRadians(p.rotation.toDouble())
            val cos = kotlin.math.abs(kotlin.math.cos(a)).toFloat()
            val sin = kotlin.math.abs(kotlin.math.sin(a)).toFloat()
            val hh = (boxW * sin + boxH * cos) / 2f
            (top + layout.height / 2f) - hh
        }
    }

    private fun layout(text: String, size: Float, width: Int, typeface: Typeface?): StaticLayout {
        val key = Key(text, size, width, typeface)
        layouts[key]?.let { return it }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface ?: Typeface.DEFAULT_BOLD
            textSize = size
        }
        val built = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        layouts[key] = built
        if (layouts.size > 12) layouts.remove(layouts.keys.first())
        return built
    }

    private fun drawWord(
        canvas: Canvas, layout: StaticLayout, text: String, r: IntRange, f: WordFrame,
        style: SubtitleStyle, size: Float, h: Int, index: Int,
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

        val save = canvas.save()
        canvas.translate(f.dx * size, f.dy * size)
        canvas.rotate(f.rotation, cx, cy)
        canvas.scale(f.scale, f.scale, cx, cy)

        if (f.box > 0f) {
            val pad = size * 0.16f
            rect.set(left - pad, lineTop + size * 0.02f, left + wordW + pad, lineBottom - size * 0.02f)
            pillPaint.color = withAlpha(style.highlightColor, alpha * f.box)
            canvas.drawRoundRect(rect, pad, pad, pillPaint)
        }
        if (f.reveal < 1f) clipFraction(canvas, left, wordW, lineTop - size, lineBottom + size, f.reveal, rtl)

        val lineStart = layout.getLineStart(line)
        val lineEnd = layout.getLineEnd(line).coerceAtMost(text.length)
        val base = layout.paint
        val blurR = f.blur * size
        // Pass the full line range as shaping/BiDi context so mixed Arabic + Latin/number runs stay intact.
        fun run(p: Paint, dx: Float = 0f, dy: Float = 0f) =
            canvas.drawTextRun(text, start, end, lineStart, lineEnd, left + dx, baseline + dy, rtl, p)

        // Cloud puffs: soft offset copies that spread as the word dissolves.
        if (blurR > 0.5f && style.wordFx.hasOutro) {
            puffPaint.set(base)
            puffPaint.color = withAlpha(style.glowColor ?: style.color, alpha * 0.35f)
            puffPaint.maskFilter = BlurMaskFilter(blurR * 1.6f, BlurMaskFilter.Blur.NORMAL)
            val s = (index * 37 % 7 - 3) / 3f
            run(puffPaint, -blurR * (0.6f + 0.2f * s), -blurR * 0.3f)
            run(puffPaint, blurR * (0.6f - 0.2f * s), -blurR * 0.5f)
            run(puffPaint, 0f, -blurR * 0.9f)
        }
        val glowColor = style.glowColor ?: if (f.glow > 0f) style.highlightColor else null
        if (glowColor != null) {
            glowPaint.set(base)
            glowPaint.color = withAlpha(glowColor, alpha * (0.7f + 0.3f * f.glow))
            glowPaint.maskFilter = BlurMaskFilter(size * (0.16f + 0.14f * f.glow) + blurR, BlurMaskFilter.Blur.NORMAL)
            run(glowPaint)
            run(glowPaint)
        }
        val blur = if (blurR > 0.5f) BlurMaskFilter(blurR, BlurMaskFilter.Blur.NORMAL) else null
        if (style.outlineFraction > 0f) {
            strokePaint.set(base)
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeJoin = Paint.Join.ROUND
            strokePaint.color = withAlpha(style.outlineColor, alpha)
            strokePaint.strokeWidth = style.outlineFraction * h * 2
            strokePaint.maskFilter = blur
            run(strokePaint)
        }
        val top = mix(style.color, style.highlightColor, f.highlight)
        fillPaint.set(base)
        fillPaint.color = withAlpha(top, alpha)
        fillPaint.maskFilter = blur
        fillPaint.shader = style.gradientColor?.let { bottom ->
            LinearGradient(0f, lineTop, 0f, lineBottom, withAlpha(top, alpha), withAlpha(mix(bottom, style.highlightColor, f.highlight), alpha), Shader.TileMode.CLAMP)
        }
        if (style.shadow) {
            fillPaint.setShadowLayer(size * 0.09f, 0f, size * 0.05f, withAlpha(0xFF000000.toInt(), alpha * 0.65f))
        } else {
            fillPaint.clearShadowLayer()
        }
        run(fillPaint)
        if (f.fill > 0f) {
            clipFraction(canvas, left, wordW, lineTop - size, lineBottom + size, f.fill, rtl)
            wipePaint.set(base)
            wipePaint.color = withAlpha(style.highlightColor, alpha)
            wipePaint.maskFilter = blur
            run(wipePaint)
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
