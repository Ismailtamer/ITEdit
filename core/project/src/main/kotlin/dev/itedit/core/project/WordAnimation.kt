package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** How each caption word moves as it is spoken (word-synced styles). */
@Serializable
enum class WordFx(val label: String, val hasOutro: Boolean = false) {
    NONE("None"),
    HIGHLIGHT("Highlight"),
    KARAOKE("Karaoke"),
    BOX("Box"),
    POP("Pop"),
    BOUNCE("Bounce"),
    REVEAL("Reveal"),
    CLOUD("Cloud", hasOutro = true),
    BLUR_IN("Blur in"),
    SLIDE_UP("Slide up"),
    TYPEWRITER("Typewriter"),
    ZOOM("Zoom"),
    WAVE("Wave"),
    GLOW("Glow"),
    SHAKE("Shake"),
    LYRICS("Lyrics"),
    KASHIDA("Kashida"),
}

/**
 * The look of one word at one moment. Offsets, blur and glow are fractions of the text size; [fill] is how much of
 * the word, in reading direction, has the highlight color (karaoke wipe); [reveal] is how much of it is drawn at all
 * (typewriter wipe, safe for joined Arabic letters because it clips instead of cutting the text).
 */
data class WordFrame(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val rotation: Float = 0f,
    val blur: Float = 0f,
    val highlight: Float = 0f,
    val fill: Float = 0f,
    val reveal: Float = 1f,
    val box: Float = 0f,
    val glow: Float = 0f,
    val kashida: Int = 0,
) {
    val visible: Boolean get() = alpha > 0.004f && reveal > 0f
}

/** Pure timing math for word-synced captions; the renderer in core:media only draws what this returns. */
object WordAnimation {
    const val IN_US = 260_000L
    const val CLOUD_OUT_US = 650_000L
    private const val GAP_BREAK_US = 700_000L

    /**
     * Splits [words] into screens of at most [perScreen] words (0 = the whole caption on one screen). A screen also
     * ends after a long pause or after a sentence end, like the chunked styles of short-form editors.
     */
    fun groups(text: String, words: List<WordTiming>, perScreen: Int): List<IntRange> {
        if (words.isEmpty()) return emptyList()
        if (perScreen <= 0) return listOf(words.indices)
        val out = ArrayList<IntRange>()
        var start = 0
        for (i in words.indices) {
            val w = words[i]
            val next = words.getOrNull(i + 1)
            val full = i - start + 1 >= perScreen && !w.fixed
            val pause = next != null && next.startUs - w.endUs >= GAP_BREAK_US
            val sentence = !w.fixed && text.getOrNull(w.end - 1)?.let { it in ".!?؟…" } == true
            if (next == null || full || pause || sentence) {
                out += start..i
                start = i + 1
            }
        }
        return out
    }

    /** Index into [groups] of the screen shown at [timeUs]: from its first word until the next screen's first word. */
    fun activeGroup(groups: List<IntRange>, words: List<WordTiming>, timeUs: Long): Int {
        if (groups.isEmpty()) return -1
        val i = groups.indexOfLast { g -> words.firstTimed(g)?.let { it.startUs <= timeUs } ?: true }
        return i.coerceAtLeast(0)
    }

    private fun List<WordTiming>.firstTimed(g: IntRange) = g.map { this[it] }.firstOrNull { !it.fixed }

    /**
     * Frame of word [index] at [timeUs]. [nextStartUs] is when the next word starts (null for the last word) and
     * [cueEndUs] when the caption ends; outros like [WordFx.CLOUD] finish by then.
     */
    fun frame(fx: WordFx, words: List<WordTiming>, index: Int, timeUs: Long, cueEndUs: Long): WordFrame {
        val w = words[index]
        if (w.fixed) return WordFrame()
        val t = timeUs
        val spoken = t >= w.startUs
        val active = spoken && t < maxOf(w.endUs, words.getOrNull(index + 1)?.startUs ?: w.endUs).coerceAtMost(cueEndUs)
        val pIn = ramp(t - w.startUs, IN_US)
        val hi = if (active) ramp(t - w.startUs, 80_000) else 0f
        return when (fx) {
            WordFx.NONE -> WordFrame()
            WordFx.HIGHLIGHT -> WordFrame(highlight = hi)
            WordFx.KARAOKE -> WordFrame(fill = if (!spoken) 0f else ramp(t - w.startUs, (w.endUs - w.startUs).coerceAtLeast(1)))
            WordFx.BOX -> WordFrame(box = hi, highlight = hi)
            WordFx.POP -> WordFrame(scale = 1f + 0.28f * bump(t - w.startUs, 240_000), highlight = hi)
            WordFx.BOUNCE -> WordFrame(dy = -0.35f * bump(t - w.startUs, 320_000), highlight = hi)
            WordFx.REVEAL -> if (!spoken) hidden() else WordFrame(alpha = pIn, dy = 0.25f * (1 - pIn))
            WordFx.BLUR_IN -> if (!spoken) hidden() else WordFrame(alpha = pIn, blur = 0.45f * (1 - pIn))
            WordFx.SLIDE_UP -> if (!spoken) hidden() else WordFrame(alpha = pIn, dy = 0.7f * (1 - ease(pIn)))
            WordFx.ZOOM -> if (!spoken) hidden() else WordFrame(alpha = pIn, scale = 1.7f - 0.7f * ease(pIn))
            WordFx.TYPEWRITER -> if (!spoken) hidden() else WordFrame(reveal = ramp(t - w.startUs, minOf(300_000, (w.endUs - w.startUs).coerceAtLeast(1))))
            WordFx.WAVE -> WordFrame(dy = 0.14f * sin((2 * PI * (t % 1_200_000) / 1_200_000 - index * 0.7)).toFloat(), highlight = hi)
            WordFx.GLOW -> WordFrame(glow = hi, highlight = hi, scale = 1f + 0.06f * hi)
            WordFx.SHAKE -> {
                val decay = if (active) 1f - ramp(t - w.startUs, 400_000) else 0f
                val wob = sin(t / 18_000.0).toFloat()
                WordFrame(rotation = 7f * wob * decay, dx = 0.04f * wob * decay, highlight = hi)
            }
            WordFx.LYRICS -> WordFrame(alpha = if (spoken) 1f else 0.38f, highlight = hi, scale = 1f + 0.05f * hi)
            WordFx.KASHIDA -> WordFrame(kashida = if (active) (4 * ease(ramp(t - w.startUs, 300_000))).roundToInt() else 0, highlight = hi)
            WordFx.CLOUD -> cloud(w, words.getOrNull(index + 1)?.startUs, t, cueEndUs)
        }
    }

    /** Condenses out of a haze when spoken, then drifts up, swells and blurs away like smoke as the next word comes. */
    private fun cloud(w: WordTiming, nextStartUs: Long?, t: Long, cueEndUs: Long): WordFrame {
        if (t < w.startUs) return hidden()
        val outStart = (nextStartUs ?: (cueEndUs - CLOUD_OUT_US)).coerceAtLeast(w.startUs + IN_US / 2)
        if (t >= outStart) {
            val q = ease(ramp(t - outStart, CLOUD_OUT_US))
            return WordFrame(alpha = 1f - q, blur = 0.7f * q, dy = -0.55f * q, scale = 1f + 0.4f * q)
        }
        val p = ramp(t - w.startUs, IN_US)
        return WordFrame(alpha = p, blur = 0.4f * (1 - p), scale = 0.92f + 0.08f * ease(p))
    }

    private fun hidden() = WordFrame(alpha = 0f)

    private fun ramp(dt: Long, len: Long): Float = (dt.toFloat() / len).coerceIn(0f, 1f)

    private fun ease(p: Float): Float = 1f - (1f - p) * (1f - p)

    /** 0 -> 1 -> 0 over [len]. */
    private fun bump(dt: Long, len: Long): Float = if (dt < 0 || dt >= len) 0f else sin(PI * dt / len).toFloat()
}
