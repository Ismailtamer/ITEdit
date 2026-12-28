package dev.itedit.core.ai

import dev.itedit.core.project.ScriptAlign

/** Checks that lyrics found online really are the song the user means, and strips web-page junk from them. */
object LyricsMatch {
    // Folded forms (no spaces): "اسمع" alone is a real lyric word, so only the page phrases are listed.
    private val JUNK_WORDS = listOf("اسمعموسيقي", "اسمعالان", "استماع", "اعجاب", "مشاهد", "تحميل", "listen", "likes", "views", "download")
    private val COUNT = Regex("""^[\d.,\s]*[KkMm]?$""")
    private val COUNT_INLINE = Regex("""\d[\d.,]*\s*[KkMm]\b""")

    /** A word folded for comparison: Arabic marks, alef/ya/ta marbuta forms folded, leading "ال" dropped. */
    private fun fold(word: String): String = ScriptAlign.key(word).let { if (it.length > 4 && it.startsWith("ال")) it.drop(2) else it }

    private fun words(text: String): List<String> = text.split(Regex("\\s+")).map(::fold).filter { it.length >= 2 }

    /** [lyrics] without lines that are page text (listen and like counts, links, copyright, bare numbers). */
    fun clean(lyrics: String): String = lyrics.lines().map { it.trim() }.filterNot { l ->
        val folded = ScriptAlign.key(l)
        l.isNotEmpty() && (
            COUNT.matches(l) || COUNT_INLINE.containsMatchIn(l) || "http" in l || "www." in l || "©" in l ||
                (l.split(Regex("\\s+")).size <= 4 && JUNK_WORDS.any { it in folded })
            )
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** The share (0..1) of [clue]'s distinct words that [lyrics] contains. 0 when the clue has fewer than two words. */
    fun coverage(clue: String, lyrics: String): Double {
        val c = words(clue).distinct()
        if (c.size < 2) return 0.0
        val l = words(lyrics).toSet()
        return c.count { it in l }.toDouble() / c.size
    }

    /**
     * The candidate whose lyrics fit the clues best (each clue scored on its own, the best taken, so one wrong clue such as
     * misheard captions cannot sink a right match), cleaned of junk. Null when no candidate reaches [min]. With no usable
     * clue there is nothing to check against, so the first candidate is returned.
     */
    fun best(clues: List<String>, candidates: List<LyricsLookup.Found>, min: Double = 0.5): LyricsLookup.Found? {
        val cleaned = candidates.map { it.copy(lyrics = clean(it.lyrics)) }.filter { it.lyrics.isNotBlank() }
        if (clues.none { words(it).distinct().size >= 2 }) return cleaned.firstOrNull()
        return cleaned.map { f -> f to clues.maxOf { coverage(it, f.lyrics) } }
            .filter { it.second >= min }.maxByOrNull { it.second }?.first
    }

    /** Other database entries worth a look beside [main]: same checks as [best] but a lower bar, best first, without a copy of [main]. */
    fun others(clues: List<String>, candidates: List<LyricsLookup.Found>, main: LyricsLookup.Found, max: Int = 4, min: Double = 0.3): List<LyricsLookup.Found> {
        val cleaned = candidates.map { it.copy(lyrics = clean(it.lyrics)) }.filter { it.lyrics.isNotBlank() }
        val mainKey = words(main.lyrics).take(12)
        return cleaned.map { f -> f to (clues.maxOfOrNull { coverage(it, f.lyrics) } ?: 0.0) }
            .filter { it.second >= min && words(it.first.lyrics).take(12) != mainKey }
            .sortedByDescending { it.second }.take(max).map { it.first.copy(via = LyricsRoute.Via.LRCLIB) }
    }
}
