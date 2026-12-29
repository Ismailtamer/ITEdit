package dev.itedit.core.project.quran

/**
 * Finds which verse(s) a recitation is, from what a speech engine heard. This only ever answers WHICH verse: the
 * heard words are compared with the Tanzil text and never end up in a caption. Several candidates come back
 * (best first) so the user picks; a weak match is reported as weak, never forced.
 *
 * Speech engines drop or change marks and sometimes whole words, so words are compared by a letter skeleton
 * ([key]) with an edit-distance tolerance, and a region is only trusted when many heard words line up in order.
 */
class QuranMatcher(quran: Quran = Quran.instance) {

    /** [range] is whole verses of one surah; [score] is the share of heard words that lined up (0..1). */
    data class Candidate(val range: VerseRange, val score: Double, val matchedWords: Int)

    private val keys: Array<String>
    private val surahOf: IntArray
    private val ayahOf: IntArray
    private val bigrams: Map<String, IntArray>

    init {
        val k = ArrayList<String>(80_000)
        val s = ArrayList<Int>(80_000)
        val a = ArrayList<Int>(80_000)
        for ((ref, text) in quran.all()) for (w in text.split(' ')) {
            val key = key(w)
            if (key.isEmpty()) continue
            k += key; s += ref.surah; a += ref.ayah
        }
        keys = k.toTypedArray()
        surahOf = s.toIntArray()
        ayahOf = a.toIntArray()
        val index = HashMap<String, MutableList<Int>>(keys.size)
        for (i in 0 until keys.size - 1) index.getOrPut(keys[i] + " " + keys[i + 1]) { ArrayList(2) } += i
        bigrams = index.mapValues { it.value.toIntArray() }
    }

    /** Up to [max] candidates for the heard [text], best first; empty when too little was heard to tell. */
    fun find(text: String, max: Int = 5): List<Candidate> {
        val heard = text.split(Regex("\\s+")).map(::key).filter { it.isNotEmpty() }
        val n = heard.size
        if (n < 2) return emptyList()
        // Votes: every heard bigram that exists in the Quran proposes where the recitation starts (corpus position - heard index).
        val hits = ArrayList<IntArray>() // [diagonal, heard index]
        for (i in 0 until n - 1) {
            val at = bigrams[heard[i] + " " + heard[i + 1]] ?: continue
            if (at.size > MAX_OCCURRENCES) continue
            for (p in at) hits += intArrayOf(p - i, i)
        }
        if (hits.isEmpty()) return emptyList()
        hits.sortBy { it[0] }
        val band = maxOf(6, n / 3)
        // Score each hit's neighbourhood by how many different heard positions agree with it.
        val scored = hits.indices.map { h ->
            val d = hits[h][0]
            var j = h
            val seen = HashSet<Int>()
            while (j < hits.size && hits[j][0] <= d + band) { seen += hits[j][1]; j++ }
            d to seen.size
        }.sortedByDescending { it.second }
        val regions = ArrayList<Int>()
        for ((d, votes) in scored) {
            if (votes < minOf(2, n - 1) || regions.size >= REGIONS) continue
            if (regions.none { kotlin.math.abs(it - d) <= n + band }) regions += d
        }
        return regions.mapNotNull { align(heard, it - band, it + n + 2 * band) }
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.range.surah }.thenBy { it.range.from })
            .distinctBy { it.range }
            .take(max)
    }

    /** Aligns the heard words with the corpus in [from, to): free corpus ends, so the recitation can start or stop anywhere in it. */
    private fun align(heard: List<String>, from: Int, to: Int): Candidate? {
        val lo = maxOf(0, from)
        val hi = minOf(keys.size, to)
        val m = hi - lo
        val n = heard.size
        if (m <= 0) return null
        // score[i][j]: best score aligning heard[0 until i] ending at corpus lo+j; dir 1 = diagonal, 2 = skip heard, 3 = skip corpus.
        val score = Array(n + 1) { IntArray(m + 1) }
        val dir = Array(n + 1) { ByteArray(m + 1) }
        for (i in 1..n) { score[i][0] = -i; dir[i][0] = 2 }
        for (i in 1..n) for (j in 1..m) {
            val sim = similarity(heard[i - 1], keys[lo + j - 1])
            val diag = score[i - 1][j - 1] + if (sim >= MATCH) 3 else -2
            val skipHeard = score[i - 1][j] - 1
            val skipCorpus = score[i][j - 1] - 1
            if (diag >= skipHeard && diag >= skipCorpus) { score[i][j] = diag; dir[i][j] = 1 }
            else if (skipHeard >= skipCorpus) { score[i][j] = skipHeard; dir[i][j] = 2 }
            else { score[i][j] = skipCorpus; dir[i][j] = 3 }
        }
        var end = 0
        for (j in 1..m) if (score[n][j] > score[n][end]) end = j
        val matched = ArrayList<Int>()
        var i = n
        var j = end
        while (i > 0 && j > 0) {
            when (dir[i][j].toInt()) {
                1 -> { if (similarity(heard[i - 1], keys[lo + j - 1]) >= MATCH) matched += lo + j - 1; i--; j-- }
                2 -> i--
                else -> j--
            }
        }
        if (matched.size < minOf(2, n)) return null
        // One surah per candidate: the one most matched words fall in.
        val surah = matched.groupingBy { surahOf[it] }.eachCount().maxByOrNull { it.value }!!.key
        val inSurah = matched.filter { surahOf[it] == surah }
        val range = VerseRange(surah, inSurah.minOf { ayahOf[it] }, inSurah.maxOf { ayahOf[it] })
        return Candidate(range, inSurah.size.toDouble() / n, inSurah.size)
    }

    companion object {
        private const val MAX_OCCURRENCES = 80
        private const val REGIONS = 12
        private const val MATCH = 0.7

        /**
         * A word's letter skeleton: marks, small Quranic signs and tatweel dropped; hamza seats, alef forms, alef
         * maqsura and ta marbuta folded; every alef removed (the Uthmani script leaves many out that speech engines
         * write, e.g. the long alef of العالمين).
         */
        fun key(word: String): String = buildString {
            for (c in word) {
                if (c in '\u0610'..'\u061A' || c in '\u064B'..'\u065F' || c == '\u0670' || c in '\u06D6'..'\u06ED' || c == '\u0640') continue
                when (c) {
                    'ا', 'أ', 'إ', 'آ', 'ٱ', 'ء' -> Unit
                    'ؤ' -> append('و')
                    'ئ', 'ى', 'ی' -> append('ي')
                    'ة' -> append('ه')
                    else -> if (c.isLetter()) append(c)
                }
            }
        }

        /** 1 for equal skeletons, falling with edit distance. */
        internal fun similarity(a: String, b: String): Double {
            if (a == b) return 1.0
            val longest = maxOf(a.length, b.length)
            if (longest == 0 || kotlin.math.abs(a.length - b.length) * 3 > longest) return 0.0
            var prev = IntArray(b.length + 1) { it }
            for (x in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = x
                for (y in 1..b.length) cur[y] = minOf(prev[y] + 1, cur[y - 1] + 1, prev[y - 1] + if (a[x - 1] == b[y - 1]) 0 else 1)
                prev = cur
            }
            return 1.0 - prev[b.length].toDouble() / longest
        }
    }
}
