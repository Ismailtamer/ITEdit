package dev.itedit.core.subtitle

/** Reader for YouTube .sbv captions: `0:00:01.000,0:00:03.500` followed by text lines, blank-line separated. */
object SbvCodec {
    private val timing = Regex("""^\s*(\d+):(\d{1,2}):(\d{1,2})\.(\d{1,3})\s*,\s*(\d+):(\d{1,2}):(\d{1,2})\.(\d{1,3})\s*$""")

    fun parse(input: String): List<SubtitleCue> =
        input.removePrefix("﻿").replace("\r\n", "\n").split(Regex("\n\\s*\n")).mapNotNull { block ->
            val lines = block.trim('\n').split('\n')
            val g = timing.matchEntire(lines.first())?.groupValues ?: return@mapNotNull null
            val text = lines.drop(1).joinToString("\n").trim()
            if (text.isEmpty()) null else SubtitleCue(toUs(g, 1), toUs(g, 5), text)
        }

    fun serialize(cues: List<SubtitleCue>): String = cues.joinToString("\n") { c ->
        "${clock(c.startUs)},${clock(c.endUs)}\n${c.text}\n"
    }

    private fun clock(us: Long): String {
        val ms = us / 1_000
        return "%d:%02d:%02d.%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000)
    }

    private fun toUs(g: List<String>, i: Int): Long =
        ((g[i].toLong() * 3600 + g[i + 1].toLong() * 60 + g[i + 2].toLong()) * 1_000 + g[i + 3].padEnd(3, '0').toLong()) * 1_000
}
