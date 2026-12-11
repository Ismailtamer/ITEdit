package dev.itedit.core.subtitle

import java.text.Normalizer
import kotlin.math.roundToLong

/**
 * Pro subtitle utilities (N-32): timing repair, find and replace, QA checks, cue merge and line wrapping. Pure
 * functions over cue lists; texts and speakers are kept, cue order is by start time.
 */
object CueTools {
    /** Moves every cue by [deltaUs]; cues pushed before 0 are clipped, ones left with no length are dropped. */
    fun shift(cues: List<SubtitleCue>, deltaUs: Long): List<SubtitleCue> =
        cues.mapNotNull { c ->
            val s = (c.startUs + deltaUs).coerceAtLeast(0)
            val e = c.endUs + deltaUs
            if (e <= s) null else c.copy(startUs = s, endUs = e)
        }

    /**
     * Two-point resync: the first cue starts at [firstUs] and the last cue starts at [lastUs]; everything between
     * is stretched linearly, which fixes both offset and drift (e.g. a file made for a different cut or frame rate).
     */
    fun resync(cues: List<SubtitleCue>, firstUs: Long, lastUs: Long): List<SubtitleCue> {
        val sorted = cues.sortedBy { it.startUs }
        if (sorted.size < 2) return shift(sorted, firstUs - (sorted.firstOrNull()?.startUs ?: 0))
        val a = sorted.first().startUs.toDouble()
        val b = sorted.last().startUs.toDouble()
        if (b <= a) return shift(sorted, firstUs - a.toLong())
        val k = (lastUs - firstUs) / (b - a)
        fun map(t: Long) = (firstUs + (t - a) * k).roundToLong()
        return sorted.mapNotNull { c ->
            val s = map(c.startUs).coerceAtLeast(0)
            val e = map(c.endUs)
            if (e <= s) null else c.copy(startUs = s, endUs = e)
        }
    }

    /** Retimes cues made for [fromFps] video to play with the same frames at [toFps] (e.g. 23.976 to 25). */
    fun convertFps(cues: List<SubtitleCue>, fromFps: Double, toFps: Double): List<SubtitleCue> {
        require(fromFps > 0 && toFps > 0)
        val k = fromFps / toFps
        return cues.map { it.copy(startUs = (it.startUs * k).roundToLong(), endUs = (it.endUs * k).roundToLong()) }
    }

    /** Folds case, accents and Arabic tashkeel/tatweel away, keeping a map back to the original indices. */
    private fun fold(text: String, ignoreCase: Boolean, ignoreMarks: Boolean): Pair<String, IntArray> {
        val out = StringBuilder()
        val map = ArrayList<Int>()
        for ((i, ch) in text.withIndex()) {
            val parts = if (ignoreMarks) Normalizer.normalize(ch.toString(), Normalizer.Form.NFD) else ch.toString()
            for (p in parts) {
                if (ignoreMarks && (Character.getType(p) == Character.NON_SPACING_MARK.toInt() || p == 'ـ')) continue
                out.append(if (ignoreCase) p.lowercaseChar() else p)
                map += i
            }
        }
        map += text.length
        return out.toString() to map.toIntArray()
    }

    /** Ranges of [find] in [text], matching without case and/or diacritics (tashkeel) as asked. */
    fun matches(text: String, find: String, ignoreCase: Boolean = true, ignoreMarks: Boolean = true): List<IntRange> {
        if (find.isEmpty()) return emptyList()
        val (hay, map) = fold(text, ignoreCase, ignoreMarks)
        val needle = fold(find, ignoreCase, ignoreMarks).first
        if (needle.isEmpty()) return emptyList()
        val out = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val at = hay.indexOf(needle, from)
            if (at < 0) break
            val endFolded = at + needle.length
            // Extend over trailing marks of the last matched letter so "replace" doesn't leave orphan diacritics.
            var end = map[endFolded]
            while (end < text.length && ignoreMarks && (Character.getType(text[end]) == Character.NON_SPACING_MARK.toInt() || text[end] == 'ـ')) end++
            out += map[at] until end
            from = endFolded
        }
        return out
    }

    /** Replaces every match in every cue; returns the cues and the number of replacements. */
    fun replaceAll(cues: List<SubtitleCue>, find: String, replace: String, ignoreCase: Boolean = true, ignoreMarks: Boolean = true): Pair<List<SubtitleCue>, Int> {
        var count = 0
        val next = cues.map { c ->
            val ranges = matches(c.text, find, ignoreCase, ignoreMarks)
            if (ranges.isEmpty()) return@map c
            count += ranges.size
            val sb = StringBuilder(c.text)
            for (r in ranges.reversed()) sb.replace(r.first, r.last + 1, replace)
            c.copy(text = sb.toString())
        }
        return next to count
    }

    enum class IssueKind(val label: String) { OVERLAP("Overlap"), FAST("Too fast"), SHORT("Too short"), LONG("Too long"), GAP("Tiny gap"), EMPTY("Empty") }

    data class Issue(val index: Int, val kind: IssueKind, val detail: String)

    data class QaRules(
        val maxCps: Double = 20.0,
        val minDurationUs: Long = 833_000,
        val maxDurationUs: Long = 7_000_000,
        /** Gaps shorter than this between cues flicker; 2 frames at 24 fps. */
        val minGapUs: Long = 83_000,
    )

    /** Reading speed in characters per second, spaces and line breaks not counted. */
    fun cps(c: SubtitleCue): Double {
        val chars = c.text.count { !it.isWhitespace() }
        val s = (c.endUs - c.startUs) / 1e6
        return if (s <= 0) Double.POSITIVE_INFINITY else chars / s
    }

    /** QA scan in time order; [Issue.index] points into the sorted list. */
    fun qa(cues: List<SubtitleCue>, rules: QaRules = QaRules()): List<Issue> {
        val sorted = cues.sortedBy { it.startUs }
        val out = mutableListOf<Issue>()
        sorted.forEachIndexed { i, c ->
            val d = c.endUs - c.startUs
            if (c.text.isBlank()) out += Issue(i, IssueKind.EMPTY, "No text")
            val cps = cps(c)
            if (c.text.isNotBlank() && cps > rules.maxCps) out += Issue(i, IssueKind.FAST, "%.0f chars/s".format(cps))
            if (d < rules.minDurationUs) out += Issue(i, IssueKind.SHORT, "%.2f s".format(d / 1e6))
            if (d > rules.maxDurationUs) out += Issue(i, IssueKind.LONG, "%.1f s".format(d / 1e6))
            sorted.getOrNull(i + 1)?.let { n ->
                val gap = n.startUs - c.endUs
                if (gap < 0) out += Issue(i, IssueKind.OVERLAP, "%.2f s into the next".format(-gap / 1e6))
                else if (gap in 1 until rules.minGapUs) out += Issue(i, IssueKind.GAP, "%d ms".format(gap / 1000))
            }
        }
        return out
    }

    /** Closes tiny gaps by extending each cue to the next one's start (a common 1-tap QA fix). */
    fun closeGaps(cues: List<SubtitleCue>, minGapUs: Long = QaRules().minGapUs): List<SubtitleCue> {
        val sorted = cues.sortedBy { it.startUs }
        return sorted.mapIndexed { i, c ->
            val next = sorted.getOrNull(i + 1) ?: return@mapIndexed c
            val gap = next.startUs - c.endUs
            if (gap in 1 until minGapUs) c.copy(endUs = next.startUs) else c
        }
    }

    /** One cue from [a] and the cue after it: from a's start to b's end, texts on two lines. */
    fun merge(a: SubtitleCue, b: SubtitleCue): SubtitleCue =
        a.copy(startUs = minOf(a.startUs, b.startUs), endUs = maxOf(a.endUs, b.endUs), text = (a.text.trim() + "\n" + b.text.trim()).trim())

    /**
     * Wraps [text] to at most [maxCpl] characters per line and [maxLines] lines, balancing line lengths (bottom
     * line not much longer than the top). Words stay whole; scripts without spaces (CJK) break between characters.
     * Overflow beyond [maxLines] stays on the last line.
     */
    fun wrap(text: String, maxCpl: Int = 42, maxLines: Int = 2): String {
        val flat = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (flat.length <= maxCpl) return flat
        val tokens = if (flat.contains(' ')) flat.split(' ') else flat.map { it.toString() }
        val sep = if (flat.contains(' ')) " " else ""
        val lines = (flat.length + maxCpl - 1) / maxCpl
        val n = lines.coerceIn(1, maxLines)
        val target = flat.length / n.toDouble()
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        for (t in tokens) {
            val add = if (cur.isEmpty()) t.length else cur.length + sep.length + t.length
            if (cur.isNotEmpty() && out.size < n - 1 && (add > maxCpl || cur.length >= target)) {
                out += cur.toString(); cur = StringBuilder()
            }
            if (cur.isNotEmpty()) cur.append(sep)
            cur.append(t)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out.joinToString("\n")
    }
}
