package dev.itedit.core.media

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.text.StaticLayout
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.KineticFx
import dev.itedit.core.project.KineticKind
import dev.itedit.core.project.KineticMath
import dev.itedit.core.project.KineticUnit

private const val MAX_UNITS = 80

/** The text ranges that move separately. Arabic never splits inside a word, so letters become words there. */
private fun kineticUnits(layout: StaticLayout, text: String, unit: KineticUnit, words: List<IntRange>?, write: Boolean): List<IntRange> {
    fun wordRanges(): List<IntRange> = words ?: buildList {
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            val start = i
            while (i < text.length && !text[i].isWhitespace()) i++
            add(start until i)
        }
    }
    val units = when {
        unit == KineticUnit.LINE -> (0 until layout.lineCount).mapNotNull { l ->
            val s = layout.getLineStart(l)
            val e = layout.getLineEnd(l).coerceAtMost(text.length)
            val trimmed = text.substring(s, e).trimEnd()
            if (trimmed.isEmpty()) null else s until s + trimmed.length
        }
        // Write-on reveals each letter of the whole shaped text in place (a clip, not a split), so Arabic can do it too.
        unit == KineticUnit.LETTER && (write || !ArabicText.hasArabic(text)) -> buildList {
            var i = 0
            while (i < text.length) {
                val n = Character.charCount(text.codePointAt(i))
                val type = Character.getType(text.codePointAt(i))
                val mark = type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
                if (mark && isNotEmpty() && last().last == i - 1) { val prev = removeAt(lastIndex); add(prev.first until i + n) }
                else if (!text[i].isWhitespace()) add(i until i + n)
                i += n
            }
        }
        else -> wordRanges()
    }
    return if (units.size > MAX_UNITS) wordRanges() else units
}

/**
 * Kinetic typography: draws [content] (the whole styled text, laid out as [layout]) once per word, letter or line,
 * each clipped to its own box and moved by [KineticMath]. Arabic always moves as whole words so joined letters stay
 * intact. [words] gives the word ranges when the caller knows them (captions), and [speechStartsUs] the time each of
 * those words is spoken (used when the effect is synced to speech).
 */
internal fun drawKinetic(
    canvas: Canvas, layout: StaticLayout, text: String, k: KineticFx, localUs: Long, clipUs: Long, size: Float,
    words: List<IntRange>? = null, speechStartsUs: List<Long>? = null, content: () -> Unit,
) {
    if (!k.isOn) { content(); return }
    val write = k.kind == KineticKind.WRITE
    val units = kineticUnits(layout, text, k.unit, words, write)
    if (units.isEmpty()) { content(); return }
    val order = KineticMath.order(k.order, units.size)
    val sync = k.syncToSpeech && words != null && units.size == words.size && speechStartsUs?.size == units.size
    val path = Path()
    val rect = RectF()
    val centerX = layout.width / 2f
    for ((rank, range) in units.withIndex()) {
        val f = KineticMath.frame(k, rank, order[rank], units.size, localUs, clipUs, if (sync) speechStartsUs!![rank] else null)
        if (f.alpha <= 0.002f) continue
        path.rewind()
        layout.getSelectionPath(range.first, range.last + 1, path)
        path.computeBounds(rect, true)
        val cx = rect.centerX()
        val cy = rect.centerY()
        // Letters sit tight against each other, so they get no sideways slack; words and lines get a little for glow and stroke.
        val padX = if (write || (k.unit == KineticUnit.LETTER && !ArabicText.hasArabic(text))) 0f else size * 0.15f
        val padY = if (write) size * 0.3f else size * 0.05f
        val save = canvas.save()
        canvas.translate(f.dx * size + f.spread * (cx - centerX), f.dy * size)
        canvas.rotate(f.rotation, cx, cy)
        canvas.scale(f.scaleX, f.scaleY, cx, cy)
        if (f.rotX != 0f || f.rotY != 0f) {
            rect.inset(-size * 0.1f, -size * 0.05f)
            canvas.concat(perspectiveMatrix(rect, f.rotX, f.rotY, size * 6f))
            layout.getSelectionPath(range.first, range.last + 1, path)
            path.computeBounds(rect, true)
        }
        canvas.clipRect(rect.left - padX, rect.top - padY, rect.right + padX, rect.bottom + padY)
        if (f.alpha < 0.998f) {
            rect.set(rect.left - padX, rect.top - padY, rect.right + padX, rect.bottom + padY)
            canvas.saveLayerAlpha(rect, (f.alpha * 255).toInt())
        }
        content()
        canvas.restoreToCount(save)
    }
}
