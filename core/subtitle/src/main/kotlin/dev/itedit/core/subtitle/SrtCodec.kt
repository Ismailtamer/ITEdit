package dev.itedit.core.subtitle

/**
 * SubRip (.srt) reader/writer. Lenient on input (BOM, CRLF, missing indices, '.' as ms separator,
 * extra blank lines), strict on output (canonical "HH:MM:SS,mmm --> HH:MM:SS,mmm", 1-based indices).
 */
object SrtCodec {
    const val NAME = "srt"

    private val timing = Regex(
        """^\s*(\d{1,3}):(\d{1,2}):(\d{1,2})[,.](\d{1,3})\s*-->\s*(\d{1,3}):(\d{1,2}):(\d{1,2})[,.](\d{1,3}).*$""",
    )

    fun parse(input: String): List<SubtitleCue> {
        val lines = input.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = mutableListOf<SubtitleCue>()
        var i = 0
        while (i < lines.size) {
            while (i < lines.size && lines[i].isBlank()) i++
            if (i >= lines.size) break
            // Optional numeric index line.
            if (lines[i].trim().all { it.isDigit() } && i + 1 < lines.size && timing.matches(lines[i + 1])) i++
            val m = timing.matchEntire(lines[i]) ?: throw SubtitleParseException("Expected timing line, got '${lines[i]}'", i + 1)
            val g = m.groupValues
            val start = toUs(g[1], g[2], g[3], g[4])
            val end = toUs(g[5], g[6], g[7], g[8])
            i++
            val text = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank()) {
                if (text.isNotEmpty()) text.append('\n')
                text.append(lines[i].trimEnd())
                i++
            }
            cues += SubtitleCue(start, end, text.toString())
        }
        return cues
    }

    fun serialize(cues: List<SubtitleCue>): String = buildString {
        cues.forEachIndexed { idx, cue ->
            if (idx > 0) append('\n')
            append(idx + 1).append('\n')
            append(format(cue.startUs)).append(" --> ").append(format(cue.endUs)).append('\n')
            append(cue.text).append('\n')
        }
    }

    internal fun format(us: Long, msSeparator: Char = ','): String {
        val totalMs = us / 1_000
        val ms = totalMs % 1_000
        val totalS = totalMs / 1_000
        return "%02d:%02d:%02d%c%03d".format(totalS / 3_600, (totalS / 60) % 60, totalS % 60, msSeparator, ms)
    }

    private fun toUs(h: String, m: String, s: String, frac: String): Long {
        val ms = frac.padEnd(3, '0').toLong()
        return ((h.toLong() * 3_600 + m.toLong() * 60 + s.toLong()) * 1_000 + ms) * 1_000
    }
}
