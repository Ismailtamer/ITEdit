package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind

/**
 * Script to rough cut (P3-03). The user's script is split into beats (sentences); each beat is matched against
 * the spoken words that auto captions keep per media ([ProjectDocument.words], source time). Matching runs on the
 * phone: a fuzzy local alignment of words, so a take with a few words changed or an extra "um" still matches.
 * Every beat lists its takes best first; the user ticks beats and picks takes, and [build] turns them into normal
 * main-track clips in one undo step. The AI ([RoughCutAi] in core:ai) can add matches for paraphrased lines.
 */
object RoughCut {

    /** One usable piece of a recording: [sourceStartUs]..[sourceEndUs] of [mediaId]. [matched] of [total] script words. */
    data class Take(
        val mediaId: String,
        val sourceStartUs: Long,
        val sourceEndUs: Long,
        val spoken: String,
        val matched: Int,
        val total: Int,
        val score: Int,
        val byAi: Boolean = false,
    ) {
        val durationUs: Long get() = sourceEndUs - sourceStartUs
        val coverage: Float get() = if (total == 0) 0f else matched.toFloat() / total
    }

    data class Beat(val index: Int, val text: String, val takes: List<Take>)

    /** A run of spoken words, numbered for the AI prompt. Words [from]..[to] (inclusive) of [mediaId]'s words. */
    data class Phrase(val mediaId: String, val from: Int, val to: Int, val text: String)

    const val MIN_COVERAGE = 0.6f
    const val MAX_TAKES = 3
    private const val PRE_US = 100_000L
    private const val POST_US = 200_000L
    private const val MATCH = 2
    private const val MISS = -1
    private const val GAP = -1
    private val SENTENCE = Regex("""(?<=[.!?؟。])\s+""")

    /** Beats from the script: one per sentence, blank lines and stage directions in [brackets] skipped. */
    fun beats(script: String): List<String> = script.lines()
        .map { it.replace(Regex("""\[[^]]*]|\([^)]*\)"""), " ").trim() }
        .filter { it.isNotEmpty() }
        .flatMap { it.split(SENTENCE) }
        .map { it.trim() }
        .filter { tokens(it).isNotEmpty() }

    internal fun tokens(text: String): List<String> =
        text.lowercase().split(Regex("""[\s\-–—/]+""")).map { w -> w.filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() }

    /** Video media that have spoken words, in import order. */
    fun sources(doc: ProjectDocument): List<String> =
        doc.media.filter { it.kind == MediaKind.VIDEO && doc.words[it.id].orEmpty().isNotEmpty() }.map { it.id }

    /** Matches every beat of [script] against the spoken words of all video media. */
    fun plan(doc: ProjectDocument, script: String): List<Beat> {
        val media = sources(doc).map { id -> id to doc.words.getValue(id) }
        return beats(script).mapIndexed { i, text ->
            val beat = tokens(text)
            val takes = media.flatMap { (id, words) -> takesIn(id, words, beat, doc.mediaById(id)?.durationUs ?: 0) }
                .sortedWith(compareByDescending<Take> { it.score }.thenByDescending { it.coverage })
                .take(MAX_TAKES)
            Beat(i, text, takes)
        }
    }

    /** Up to [MAX_TAKES] non-overlapping matches of [beat] in one media's [words]. */
    internal fun takesIn(mediaId: String, words: List<SpokenWord>, beat: List<String>, mediaDurationUs: Long): List<Take> {
        // Hesitations are skipped for matching but stay inside a take's time range.
        val idx = words.indices.filter { !Fillers.isHesitation(words[it].text) && Fillers.normalize(words[it].text).isNotEmpty() }
        val spoken = idx.map { tokens(words[it].text).joinToString("") }
        val blocked = BooleanArray(spoken.size)
        val out = mutableListOf<Take>()
        repeat(MAX_TAKES) {
            val hit = align(beat, spoken, blocked) ?: return out
            val (from, to, matched, score) = hit
            val needed = if (beat.size <= 2) beat.size else maxOf(1, Math.ceil(beat.size * MIN_COVERAGE.toDouble()).toInt())
            if (matched < needed) return out
            for (k in from..to) blocked[k] = true
            out += take(mediaId, words, idx[from], idx[to], matched, beat.size, score, mediaDurationUs)
        }
        return out
    }

    private data class Hit(val from: Int, val to: Int, val matched: Int, val score: Int)

    /** Smith-Waterman over words; [blocked] words (already used takes) reset the alignment so takes never overlap. */
    private fun align(a: List<String>, b: List<String>, blocked: BooleanArray): Hit? {
        if (a.isEmpty() || b.isEmpty()) return null
        val h = Array(a.size + 1) { IntArray(b.size + 1) }
        var best = 0
        var bi = 0
        var bj = 0
        for (i in 1..a.size) for (j in 1..b.size) {
            if (blocked[j - 1]) continue
            val diag = h[i - 1][j - 1] + if (same(a[i - 1], b[j - 1])) MATCH else MISS
            val v = maxOf(0, diag, h[i - 1][j] + GAP, h[i][j - 1] + GAP)
            h[i][j] = v
            if (v > best || (v == best && v > 0 && j > bj)) { best = v; bi = i; bj = j }
        }
        if (best == 0) return null
        // Trace back to where the local alignment starts, counting matched words.
        var i = bi
        var j = bj
        var matched = 0
        var first = bj - 1
        while (i > 0 && j > 0 && h[i][j] > 0) {
            val v = h[i][j]
            val sim = same(a[i - 1], b[j - 1])
            when {
                v == h[i - 1][j - 1] + (if (sim) MATCH else MISS) -> { if (sim) matched++; first = j - 1; i--; j-- }
                v == h[i - 1][j] + GAP -> i--
                else -> { first = j - 1; j-- }
            }
        }
        return Hit(first, bj - 1, matched, best)
    }

    /** Equal words, or one typo apart for longer words ("colour"/"color", "gonna"/"gona"). */
    internal fun same(x: String, y: String): Boolean {
        if (x == y) return true
        if (minOf(x.length, y.length) < 4 || kotlin.math.abs(x.length - y.length) > 1) return false
        return editDistance(x, y) <= 1
    }

    private fun editDistance(x: String, y: String): Int {
        var prev = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            val cur = IntArray(y.length + 1)
            cur[0] = i
            for (j in 1..y.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[y.length]
    }

    /** Take for words [first]..[last] with a little air either side, never into the neighbouring words. */
    internal fun take(
        mediaId: String, words: List<SpokenWord>, first: Int, last: Int, matched: Int, total: Int, score: Int,
        mediaDurationUs: Long, byAi: Boolean = false,
    ): Take {
        val a = words[first]
        val b = words[last]
        val start = maxOf(a.startUs - PRE_US, minOf(a.startUs, words.getOrNull(first - 1)?.endUs ?: 0L), 0L)
        var end = maxOf(b.endUs, minOf(b.endUs + POST_US, words.getOrNull(last + 1)?.startUs ?: Long.MAX_VALUE))
        if (mediaDurationUs > 0) end = minOf(end, mediaDurationUs)
        val text = words.subList(first, last + 1).joinToString(" ") { it.text.trim() }
        return Take(mediaId, start, end, text, matched, total, score, byAi)
    }

    /** Spoken words grouped into short phrases (pause, sentence end or 12 words), for the AI prompt. */
    fun phrases(doc: ProjectDocument, maxWords: Int = 12, pauseUs: Long = 700_000): List<Phrase> = sources(doc).flatMap { id ->
        val words = doc.words.getValue(id)
        val out = mutableListOf<Phrase>()
        var from = 0
        for (k in words.indices) {
            val next = words.getOrNull(k + 1)
            val end = next == null || k - from + 1 >= maxWords || next.startUs - words[k].endUs > pauseUs ||
                words[k].text.trimEnd().lastOrNull() in setOf('.', '!', '?', '؟', '。')
            if (end) {
                out += Phrase(id, from, k, words.subList(from, k + 1).joinToString(" ") { it.text.trim() })
                from = k + 1
            }
        }
        out
    }

    /** A take covering phrases [first]..[last] (same media), as the AI picked them for [beat]. */
    fun takeFromPhrases(doc: ProjectDocument, phrases: List<Phrase>, first: Int, last: Int, beat: String): Take? {
        val p = phrases.getOrNull(first) ?: return null
        val q = phrases.getOrNull(last) ?: return null
        if (p.mediaId != q.mediaId || last < first) return null
        val words = doc.words[p.mediaId] ?: return null
        val wanted = tokens(beat)
        val said = words.subList(p.from, q.to + 1).flatMap { tokens(it.text) }.toMutableList()
        val matched = wanted.count { w -> said.indexOfFirst { same(w, it) }.takeIf { it >= 0 }?.let { said.removeAt(it) } != null }
        return take(p.mediaId, words, p.from, q.to, matched, wanted.size, 0, doc.mediaById(p.mediaId)?.durationUs ?: 0, byAi = true)
    }

    /**
     * Builds the rough cut on the main track: the [takes] in order, edge to edge, snapped to frames. With [replace]
     * the main track's clips are swapped out (layers linked to them are unlinked; other tracks stay as they are);
     * otherwise the takes are added after the main track's end. Clips keep the look (color, effects, audio, mask)
     * of an existing clip of the same media.
     */
    fun build(doc: ProjectDocument, takes: List<Take>, replace: Boolean, newId: () -> String): Timeline {
        val t = doc.timeline
        val main = t.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: throw EditException("No main track")
        if (main.locked) throw EditException("The main track is locked")
        if (takes.isEmpty()) return t
        val fr = t.frameRate
        val kept = if (replace) emptyList() else main.clips
        var at = if (replace) 0L else main.clips.maxOfOrNull { it.endUs } ?: 0L
        val added = takes.map { k ->
            val from = fr.snap(k.sourceStartUs)
            val to = maxOf(fr.snap(k.sourceEndUs + fr.timeOfFrame(1) / 2), from + fr.timeOfFrame(1))
            val look = t.tracks.flatMap { it.clips }.firstOrNull { it.mediaId == k.mediaId && it.speed.factor == 1f }
            val base = Clip(newId(), k.mediaId, at, from, to)
            val clip = look?.let {
                base.copy(color = it.color, effects = it.effects, audio = it.audio, chromaKey = it.chromaKey, mask = it.mask, tag = it.tag)
            } ?: base
            at = clip.endUs
            clip
        }
        val removed = if (replace) main.clips.mapTo(HashSet()) { it.id } else emptySet()
        if (t.tracks.any { tr -> tr.locked && tr.clips.any { it.anchorId in removed } }) {
            throw EditException("A locked track has layers linked to the main track; unlock it first")
        }
        return t.copy(
            tracks = t.tracks.map { tr ->
                when {
                    tr.id == main.id -> tr.copy(clips = kept + added)
                    removed.isEmpty() -> tr
                    else -> tr.copy(clips = tr.clips.map { c -> if (c.anchorId in removed) c.copy(anchorId = null) else c })
                }
            },
        )
    }
}
