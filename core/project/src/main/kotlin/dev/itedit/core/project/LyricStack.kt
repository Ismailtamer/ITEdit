package dev.itedit.core.project

import kotlinx.serialization.Serializable

/**
 * Mixed-size lyric layout for captions: one hero word of each group on its own line, big, with the other words
 * smaller on lines above and below it. [big] and [small] multiply the caption size. Null on the style = off.
 */
@Serializable
data class LyricStack(val big: Float = 1.9f, val small: Float = 0.7f)

object LyricStackMath {
    /**
     * Index (into [words]) of the hero word: the first key word when [emphasis] picks any, else the longest word.
     * -1 when there are fewer than two words (nothing to contrast).
     */
    fun hero(words: List<String>, emphasis: WordEmphasis?): Int {
        if (words.size < 2) return -1
        if (emphasis != null) {
            val key = words.indexOfFirst { WordEmphasisMath.isKeyword(emphasis, it) }
            if (key >= 0) return key
        }
        var best = 0
        var bestLen = -1
        words.forEachIndexed { i, w -> val n = WordEmphasisMath.clean(w).length; if (n > bestLen) { best = i; bestLen = n } }
        return best
    }

    /** Extra vertical move of a small word, in line heights, so the big word does not overlap its neighbours: up above it, down below it. */
    fun pushLines(s: LyricStack, above: Boolean): Float {
        val extra = (s.big.coerceIn(1f, 3f) - 1f) / 2f * 0.8f
        return if (extra == 0f) 0f else if (above) -extra else extra
    }
}
