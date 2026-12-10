package dev.itedit.core.project

/**
 * Arabic-script helpers for caption styling. Word animations split text only at spaces, so letter joins inside a
 * word are never broken; [stretch] adds kashida (tatweel, U+0640) only where both neighbours join, never inside the
 * lam-alef ligature and never between a letter and its diacritics.
 */
object ArabicText {
    const val TATWEEL = 'ـ'

    /** Letters that join only to the previous letter (the one on their right). */
    private const val RIGHT_JOIN_ONLY = "آأإاٱدذرزژڈڑوؤۆۇۈۋةۀەۃ"
    private const val ALEFS = "آأإاٱ"

    fun isArabic(c: Char): Boolean =
        c in '؀'..'ۿ' || c in 'ݐ'..'ݿ' || c in 'ࢠ'..'ࣿ' ||
            c in 'ﭐ'..'﷿' || c in 'ﹰ'..'﻿'

    fun hasArabic(s: CharSequence): Boolean = s.any(::isArabic)

    private fun isLetter(c: Char) = isArabic(c) && Character.getType(c) == Character.OTHER_LETTER.toInt() && c != 'ء'

    private fun isMark(c: Char) = Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    private fun joinsLeft(c: Char) = c == TATWEEL || (isLetter(c) && c !in RIGHT_JOIN_ONLY)

    private fun joinsRight(c: Char) = c == TATWEEL || isLetter(c)

    /** Indices where a tatweel can be inserted, after a letter and its marks, without breaking a join or ligature. */
    fun kashidaSlots(word: String): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < word.length) {
            val c = word[i]
            var j = i + 1
            while (j < word.length && isMark(word[j])) j++
            if (j < word.length && joinsLeft(c) && joinsRight(word[j]) && !(c == 'ل' && word[j] in ALEFS)) out += j
            i = j
        }
        return out
    }

    /** [word] with [count] tatweels at its last slot (the classic place, before the final letter); unchanged if none. */
    fun stretch(word: String, count: Int): String {
        if (count <= 0) return word
        val at = kashidaSlots(word).lastOrNull() ?: return word
        return word.substring(0, at) + TATWEEL.toString().repeat(count) + word.substring(at)
    }
}
