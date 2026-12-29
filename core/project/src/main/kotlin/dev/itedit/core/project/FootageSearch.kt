package dev.itedit.core.project

/**
 * Search footage by words: finds the moments on the main track where the spoken words (from auto captions) match a
 * typed phrase, in Arabic or English. Works on the phone with no download. Arabic spelling variants match (hamza
 * forms of alef, ى/ي, ة/ه, diacritics, tatweel, the definite article and one-letter prefixes). Pure, so it can
 * later be combined with an embedding model for meaning search.
 */
object FootageSearch {

    /** A matching sentence. [startUs] is the first matched word, so the playhead lands on what was searched for. */
    data class Hit(val startUs: Long, val endUs: Long, val text: String, val score: Double)

    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val ARTICLES = listOf("وبال", "وكال", "ولل", "وال", "بال", "كال", "فال", "لل", "ال")

    /** Letters folded to one form, so spelling variants of the same word are equal. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in DIACRITICS.replace(s.lowercase(), "")) {
            sb.append(
                when (c) {
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ى', 'ئ', 'ی' -> 'ي'
                    'ة' -> 'ه'
                    'ؤ' -> 'و'
                    'ک' -> 'ك'
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    else -> c
                },
            )
        }
        return sb.toString()
    }

    /** The searchable root of one word: normalised, with a leading Arabic article or one-letter prefix removed. */
    fun stem(word: String): String {
        val n = normalize(word).replace(NOT_WORD, "")
        if (n.none(ArabicText::isArabic)) return n
        ARTICLES.firstOrNull { n.startsWith(it) && n.length - it.length >= 2 }?.let { return n.removePrefix(it) }
        if (n.length >= 5 && n[0] in "وبلف") return n.substring(1)
        return n
    }

    /** 1.0 same stem, 0.7 one starts with the other (plurals, suffixes; both at least 4 letters), else 0. */
    private fun match(q: String, w: String): Double = when {
        q == w -> 1.0
        q.length >= 4 && w.length >= 4 && (w.startsWith(q) || q.startsWith(w)) -> 0.7
        else -> 0.0
    }

    /**
     * Sentences of [words] that contain at least half of the query's words, best first (ties in timeline order).
     * One-letter query words are ignored. An empty query gives no hits.
     */
    fun search(words: List<TranscriptCuts.Word>, query: String, limit: Int = 30): List<Hit> {
        val q = normalize(query).split(NOT_WORD).map(::stem).filter { it.length >= 2 }.distinct()
        if (q.isEmpty() || words.isEmpty()) return emptyList()
        val stems = words.map { stem(it.text) }
        val hits = mutableListOf<Hit>()
        for (s in TranscriptCuts.sentences(words)) {
            var total = 0.0
            var matched = 0
            var first = -1
            for (token in q) {
                var best = 0.0
                var at = -1
                for (i in s.from until s.to) {
                    val m = match(token, stems[i])
                    if (m > best) {
                        best = m
                        at = i
                    }
                }
                if (best > 0) {
                    matched++
                    total += best
                    if (first < 0 || at < first) first = at
                }
            }
            if (matched * 2 < q.size) continue
            hits += Hit(
                words[first].startUs,
                words[s.to - 1].endUs,
                words.subList(s.from, s.to).joinToString(" ") { it.text },
                total / q.size,
            )
        }
        return hits.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.startUs }).take(limit)
    }
}
