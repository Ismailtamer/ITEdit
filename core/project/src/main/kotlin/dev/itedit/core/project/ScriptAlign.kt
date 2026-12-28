package dev.itedit.core.project

/**
 * Times a script the user typed, pasted or loaded (.txt, .srt, .vtt) against what an offline speech engine heard
 * in the same audio. The engine's words are only used as time anchors: the captions keep the script's exact
 * wording and spelling. Words the engine missed or got wrong are timed between their matched neighbours.
 */
object ScriptAlign {

    /** The script's plain text: subtitle numbering, timing lines and the WEBVTT header are dropped. */
    fun plainText(raw: String): String = raw.removePrefix("\uFEFF").lineSequence()
        .map { it.trim() }
        .filter { l -> !l.startsWith("WEBVTT") && !l.contains("-->") && !(l.isNotEmpty() && l.all(Char::isDigit)) }
        .joinToString("\n")
        .replace(Regex("<[^>]+>"), "")
        .trim()

    /** Lower-case letters and digits only; Arabic marks, tatweel and alef/yeh/heh variants are folded together. */
    fun key(word: String): String = buildString {
        for (c in word) {
            if (c in '\u064B'..'\u065F' || c == '\u0640' || c == '\u0670') continue
            if (!c.isLetterOrDigit()) continue
            append(
                when (c) {
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ى', 'ی' -> 'ي'
                    'ة' -> 'ه'
                    else -> c.lowercaseChar()
                },
            )
        }
    }

    private class Heard(val startMs: Long, val endMs: Long, val key: String)

    /**
     * Returns one segment per non-blank script line, with every script word timed. Empty when the engine heard
     * nothing or the script has no words. With [onlySung], a script longer than the clip (a whole song pasted for a part of it) is
     * cut first to the span from its first to its last line that the engine actually heard, so unsung verses before and after
     * are not captioned; lines the engine missed inside that span stay. If no line can be recognised, nothing is cut.
     */
    fun align(script: String, heard: List<Transcripts.Segment>, onlySung: Boolean = false): List<Transcripts.Segment> {
        if (onlySung) sungSpan(script, heard)?.let { return align(it, heard) }
        val lines = plainText(script).lines().map { l -> l.split(Regex("\\s+")).filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }
        val words = lines.flatten()
        val ears = heard.flatMap { seg ->
            if (seg.words.isNotEmpty()) seg.words.map { Heard(it.startMs, it.endMs, key(it.text)) }
            else {
                val parts = seg.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val step = (seg.endMs - seg.startMs).toDouble() / maxOf(1, parts.size)
                parts.mapIndexed { i, p -> Heard(seg.startMs + (i * step).toLong(), seg.startMs + ((i + 1) * step).toLong(), key(p)) }
            }
        }.filter { it.key.isNotEmpty() }
        if (words.isEmpty() || ears.isEmpty()) return emptyList()

        val keys = words.map(::key)
        val match = matches(keys, ears.map { it.key })
        val begin = ears.first().startMs
        val end = maxOf(ears.last().endMs, begin + 1)

        // Anchor times for matched words, then spread the others over the gap between their neighbours by length.
        val start = LongArray(words.size)
        val stop = LongArray(words.size)
        var i = 0
        var cursor = begin
        while (i < words.size) {
            val m = match[i]
            if (m >= 0) {
                start[i] = ears[m].startMs; stop[i] = ears[m].endMs; cursor = stop[i]; i++
                continue
            }
            var j = i
            while (j < words.size && match[j] < 0) j++
            val gapEnd = if (j < words.size) ears[match[j]].startMs else end
            val from = minOf(cursor, gapEnd)
            val weights = (i until j).map { maxOf(1, keys[it].length) + 1 }
            val total = weights.sum().toDouble()
            var at = from.toDouble()
            for (k in i until j) {
                val w = (gapEnd - from) * weights[k - i] / total
                start[k] = at.toLong(); stop[k] = (at + w).toLong(); at += w
            }
            cursor = gapEnd
            i = j
        }
        // Times only move forward, each word at least 1 ms long.
        var floor = 0L
        for (k in words.indices) {
            start[k] = maxOf(start[k], floor)
            stop[k] = maxOf(stop[k], start[k] + 1)
            floor = start[k]
        }

        var n = 0
        return lines.map { line ->
            val ws = line.map { Transcripts.Word(start[n], stop[n], " " + it).also { n++ } }
            Transcripts.Segment(ws.first().startMs, ws.last().endMs, line.joinToString(" "), ws)
        }
    }

    /** The script cut to its first..last heard line, or null when every line is kept or none is recognised. */
    private fun sungSpan(script: String, heard: List<Transcripts.Segment>): String? {
        val lines = plainText(script).lines().filter { it.isNotBlank() }
        val ears = heard.flatMap { seg ->
            if (seg.words.isNotEmpty()) seg.words.map { key(it.text) } else seg.text.split(Regex("\\s+")).map(::key)
        }.filter { it.isNotEmpty() }
        if (lines.size < 2 || ears.isEmpty()) return null
        val perLine = lines.map { l -> l.split(Regex("\\s+")).filter { it.isNotEmpty() }.map(::key) }
        val match = matches(perLine.flatten(), ears)
        var n = 0
        val sung = perLine.map { ws ->
            val hit = ws.indices.count { match[n + it] >= 0 }
            n += ws.size
            hit >= minOf(2, ws.size) && hit * 10 >= ws.size * 4
        }
        val first = sung.indexOf(true)
        val last = sung.lastIndexOf(true)
        if (first < 0 || (first == 0 && last == lines.lastIndex)) return null
        return lines.subList(first, last + 1).joinToString("\n")
    }

    /** For each script word the index of the heard word it lines up with, or -1 (Needleman-Wunsch on the folded text). */
    private fun matches(a: List<String>, b: List<String>): IntArray {
        val n = a.size
        val m = b.size
        // Two score rows and a byte of direction per cell keep an hour of speech to about 80 MB.
        val dir = Array(n + 1) { ByteArray(m + 1) } // 1 diagonal, 2 skip script word, 3 skip heard word
        var prev = IntArray(m + 1) { -it }
        for (y in 1..m) dir[0][y] = 3
        for (x in 1..n) {
            val cur = IntArray(m + 1)
            cur[0] = -x; dir[x][0] = 2
            for (y in 1..m) {
                val diag = prev[y - 1] + similarity(a[x - 1], b[y - 1])
                val up = prev[y] - 1
                val left = cur[y - 1] - 1
                if (diag >= up && diag >= left) { cur[y] = diag; dir[x][y] = 1 }
                else if (up >= left) { cur[y] = up; dir[x][y] = 2 }
                else { cur[y] = left; dir[x][y] = 3 }
            }
            prev = cur
        }
        val out = IntArray(n) { -1 }
        var x = n
        var y = m
        while (x > 0 || y > 0) {
            when (dir[x][y].toInt()) {
                1 -> { if (similarity(a[x - 1], b[y - 1]) > 0) out[x - 1] = y - 1; x--; y-- }
                2 -> x--
                else -> y--
            }
        }
        return out
    }

    /** 2 for the same word, 1 for a near miss (shared start or one edit on a longer word), otherwise -1. */
    private fun similarity(p: String, q: String): Int = when {
        p == q -> 2
        p.length >= 4 && q.length >= 4 && (p.take(3) == q.take(3) || editDistance(p, q) <= 1) -> 1
        else -> -1
    }

    private fun editDistance(p: String, q: String): Int {
        var prev = IntArray(q.length + 1) { it }
        for (i in 1..p.length) {
            val cur = IntArray(q.length + 1).also { it[0] = i }
            for (j in 1..q.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (p[i - 1] == q[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[q.length]
    }
}
