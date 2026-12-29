package dev.itedit.core.project

/**
 * One-tap Shorts: picks complete moments (whole sentences) of a long, captioned video and turns each into the cuts
 * that leave only that moment. Works on [TranscriptCuts] words and sentences, so cut times match Edit by text.
 * Pure: the AI only proposes sentence ranges (see ShortsAi in core:ai); [fallback] needs no AI at all.
 */
object Shorts {

    /** A moment is sentences [from] until [to] (exclusive), spanning [startUs]..[endUs] on the timeline. */
    data class Moment(val from: Int, val to: Int, val startUs: Long, val endUs: Long, val title: String) {
        val durationUs get() = endUs - startUs
    }

    /** Wanted length. A moment may run from 60% to 140% of [targetUs] (never past [MAX_US]). */
    data class Length(val targetUs: Long) {
        val minUs get() = targetUs * 6 / 10
        val maxUs get() = minOf(targetUs * 14 / 10, MAX_US)
    }

    const val MAX_US = 90_000_000L

    /** Quiet kept before and after the first and last word, so speech never starts or stops abruptly. */
    private const val PAD_US = 150_000L

    fun moment(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>, from: Int, to: Int, title: String): Moment? {
        if (from < 0 || to > sentences.size || from >= to) return null
        val a = words[sentences[from].from].startUs
        val b = words[sentences[to - 1].to - 1].endUs
        return if (b > a) Moment(from, to, a, b, title.trim().ifEmpty { fallbackTitle(words, sentences[from]) }) else null
    }

    /** First words of the moment, used when no AI title is available. */
    fun fallbackTitle(words: List<TranscriptCuts.Word>, s: TranscriptCuts.Sentence): String =
        words.subList(s.from, minOf(s.to, s.from + 7)).joinToString(" ") { it.text }.trim().trimEnd('.', ',', '،', '!', '؟', '?')

    /**
     * Valid, non-overlapping moments from AI sentence ranges, in the order given (best first). Ranges that are far
     * too short or too long are dropped, and the rest are trimmed whole sentence by sentence to fit [length].
     */
    fun fromRanges(
        words: List<TranscriptCuts.Word>,
        sentences: List<TranscriptCuts.Sentence>,
        ranges: List<Triple<Int, Int, String>>,
        length: Length,
        max: Int,
    ): List<Moment> {
        val out = mutableListOf<Moment>()
        for ((from, toInclusive, title) in ranges) {
            val f = from.coerceAtLeast(0)
            var t = (toInclusive + 1).coerceAtMost(sentences.size)
            while (t - f > 1 && durationOf(words, sentences, f, t) > length.maxUs) t--
            val m = moment(words, sentences, f, t, title) ?: continue
            if (m.durationUs < length.minUs / 2 || m.durationUs > length.maxUs) continue
            if (out.any { it.from < m.to && m.from < it.to }) continue
            out += m
            if (out.size >= max) break
        }
        return out
    }

    /**
     * Moments without any AI: from every start sentence, grow to the wanted length on a sentence end, then keep the
     * liveliest windows (words per second, a bonus for opening on a question, a penalty for long pauses inside).
     */
    fun fallback(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>, length: Length, max: Int): List<Moment> {
        data class Scored(val m: Moment, val score: Double)
        val all = mutableListOf<Scored>()
        for (i in sentences.indices) {
            var j = i + 1
            while (j < sentences.size && durationOf(words, sentences, i, j) < length.targetUs) j++
            val m = moment(words, sentences, i, j, "") ?: continue
            if (m.durationUs < length.minUs || m.durationUs > length.maxUs) continue
            val count = sentences[j - 1].to - sentences[i].from
            val pauses = (sentences[i].from until sentences[j - 1].to - 1).sumOf { w -> (words[w + 1].startUs - words[w].endUs).coerceAtLeast(0) }
            val hook = if (words[sentences[i].to - 1].text.trimEnd().lastOrNull() in setOf('?', '؟')) 0.5 else 0.0
            val rate = count / (m.durationUs / 1e6)
            all += Scored(m, rate + hook - pauses / 1e6 / (m.durationUs / 1e6))
        }
        val out = mutableListOf<Moment>()
        for (s in all.sortedByDescending { it.score }) {
            if (out.any { it.from < s.m.to && s.m.from < it.to }) continue
            out += s.m
            if (out.size >= max) break
        }
        return out.sortedBy { it.from }
    }

    /**
     * Cuts that keep only [m] (everything before and after it, ripple closed). Each edge lands in the middle of the
     * pause next to the first or last word, at most [PAD_US] away from it.
     */
    fun cuts(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>, m: Moment, durationUs: Long): List<Fillers.Cut> {
        val first = sentences[m.from].from
        val last = sentences[m.to - 1].to - 1
        val start = words.getOrNull(first - 1)?.let { maxOf((it.endUs + words[first].startUs) / 2, words[first].startUs - PAD_US) }
            ?: maxOf(0L, words[first].startUs - PAD_US)
        val end = words.getOrNull(last + 1)?.let { minOf((words[last].endUs + it.startUs) / 2, words[last].endUs + PAD_US) }
            ?: minOf(durationUs, words[last].endUs + PAD_US)
        return buildList {
            if (start > 0) add(Fillers.Cut(0, start, ""))
            if (end < durationUs) add(Fillers.Cut(end, durationUs, ""))
        }
    }

    private fun durationOf(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>, from: Int, to: Int): Long =
        words[sentences[to - 1].to - 1].endUs - words[sentences[from].from].startUs
}
