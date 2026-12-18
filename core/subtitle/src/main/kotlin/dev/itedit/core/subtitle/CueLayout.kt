package dev.itedit.core.subtitle

import java.text.Normalizer
import kotlin.math.roundToLong

/**
 * Caption layout and script matching. Pure functions over cue lists.
 * - [reflow]: how many words per line and how many lines per caption (one, two, three, or auto).
 * - [alignScript]: replace what the speech recogniser heard with the text the speaker meant (a pasted speech),
 *   keeping the timing of the audio.
 */
object CueLayout {
    /**
     * Re-cuts [cues] so each shows at most [lines] lines of [wordsPerLine] words. A cue with more words is split in
     * time, in proportion to text length. [wordsPerLine] <= 0 is Auto: cues stay whole and are wrapped to two lines.
     * Text without spaces (CJK) is only wrapped.
     */
    fun reflow(cues: List<SubtitleCue>, wordsPerLine: Int, lines: Int): List<SubtitleCue> {
        val maxLines = lines.coerceIn(1, 3)
        return cues.flatMap { c ->
            val words = c.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (wordsPerLine <= 0 || words.size < 2) return@flatMap listOf(c.copy(text = CueTools.wrap(c.text, 42, if (wordsPerLine <= 0) 2 else maxLines)))
            val pages = words.chunked(wordsPerLine * maxLines)
            if (pages.size == 1) return@flatMap listOf(c.copy(text = pageText(pages[0], wordsPerLine)))
            val total = pages.sumOf { p -> p.sumOf { it.length + 1 } }.toDouble()
            var at = c.startUs
            var used = 0.0
            pages.mapIndexed { i, p ->
                used += p.sumOf { it.length + 1 }
                val end = if (i == pages.lastIndex) c.endUs else c.startUs + ((c.endUs - c.startUs) * used / total).roundToLong()
                SubtitleCue(at, end, pageText(p, wordsPerLine), c.speaker).also { at = end }
            }
        }
    }

    private fun pageText(words: List<String>, wordsPerLine: Int) = words.chunked(wordsPerLine).joinToString("\n") { it.joinToString(" ") }

    private fun norm(w: String): String =
        Normalizer.normalize(w, Normalizer.Form.NFD).filter { it.isLetterOrDigit() }.lowercase()

    private class Tok(val text: String, val startUs: Long, val endUs: Long) { val key = norm(text) }

    /**
     * Sets the text of [heard] cues from [script], keeping the audio timing. Both are split into words and lined up
     * with a longest-common-subsequence match (so mishearings, dropped and extra words do not shift later lines);
     * script words with no heard partner take a time between their neighbours. The script is cut into captions at
     * line breaks and sentence ends, and long sentences at [maxWords] words. Speakers are copied from the cue
     * heard at each caption's start. Returns [heard] unchanged when nothing matches (script is for other audio).
     */
    fun alignScript(heard: List<SubtitleCue>, script: String, maxWords: Int = 12): List<SubtitleCue> {
        val sorted = heard.sortedBy { it.startUs }
        // Heard words: spread over each cue by letter count (word timing is kept elsewhere, cues are enough here).
        val h = ArrayList<Tok>()
        val owner = ArrayList<SubtitleCue>()
        for (c in sorted) {
            val ws = c.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val total = ws.sumOf { it.length + 1 }.coerceAtLeast(1).toDouble()
            var used = 0.0
            for (w in ws) {
                val s = c.startUs + ((c.endUs - c.startUs) * used / total).roundToLong()
                used += w.length + 1
                h += Tok(w, s, c.startUs + ((c.endUs - c.startUs) * used / total).roundToLong()); owner += c
            }
        }
        val chunks = splitScript(script, maxWords)
        val sw = chunks.flatMap { ch -> ch.map { it } }
        if (h.isEmpty() || sw.isEmpty()) return heard
        val sk = sw.map { norm(it) }
        // LCS table over normalised keys.
        val n = h.size; val m = sw.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            dp[i][j] = if (h[i].key.isNotEmpty() && h[i].key == sk[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        if (dp[0][0] == 0) return heard
        val hitStart = arrayOfNulls<Long>(m); val hitEnd = arrayOfNulls<Long>(m); val hitIdx = IntArray(m) { -1 }
        var i = 0; var j = 0
        while (i < n && j < m) {
            when {
                h[i].key.isNotEmpty() && h[i].key == sk[j] -> { hitStart[j] = h[i].startUs; hitEnd[j] = h[i].endUs; hitIdx[j] = i; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        // Fill unmatched script words between matched neighbours, evenly.
        val first = hitStart.indexOfFirst { it != null }; val last = hitStart.indexOfLast { it != null }
        val st = LongArray(m); val en = LongArray(m)
        var k = 0
        while (k < m) {
            if (hitStart[k] != null) { st[k] = hitStart[k]!!; en[k] = hitEnd[k]!!; k++; continue }
            var e = k
            while (e < m && hitStart[e] == null) e++
            val from = if (k > 0) en[k - 1] else sorted.first().startUs
            val to = if (e < m) hitStart[e]!! else sorted.last().endUs
            val len = e - k
            for (q in 0 until len) {
                st[k + q] = from + (to - from) * q / len
                en[k + q] = from + (to - from) * (q + 1) / len
            }
            k = e
        }
        val out = ArrayList<SubtitleCue>()
        var w = 0
        for (ch in chunks) {
            val a = w; val b = w + ch.size - 1; w += ch.size
            val s = st[a]; var e = en[b]
            if (e <= s) e = s + 1
            val who = hitIdx.slice(a..b).firstOrNull { it >= 0 }?.let { owner[it].speaker }
            out += SubtitleCue(s, e, ch.joinToString(" "), who)
        }
        // Keep captions in order and non-overlapping.
        for (x in 1 until out.size) if (out[x].startUs < out[x - 1].endUs) out[x - 1] = out[x - 1].copy(endUs = maxOf(out[x - 1].startUs + 1, out[x].startUs))
        return if (first < 0 || last < 0) heard else out
    }

    private fun splitScript(script: String, maxWords: Int): List<List<String>> {
        val out = ArrayList<List<String>>()
        for (line in script.lines()) {
            val sentences = line.split(Regex("(?<=[.!?؟。])\\s+"))
            for (s in sentences) {
                val ws = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (ws.isEmpty()) continue
                val parts = (ws.size + maxWords - 1) / maxWords
                val per = (ws.size + parts - 1) / parts
                ws.chunked(per).forEach { out += it }
            }
        }
        return out
    }
}
