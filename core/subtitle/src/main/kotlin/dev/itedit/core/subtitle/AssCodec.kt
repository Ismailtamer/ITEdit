package dev.itedit.core.subtitle

/**
 * Reader for Advanced SubStation Alpha (.ass) and SubStation Alpha (.ssa) files: timings and text only.
 * Override tags like `{\b1}` are dropped, `\N` / `\n` become line breaks and `\h` a space. Styles, positions
 * and karaoke are ignored (full ASS rendering needs FFmpeg/libass, Phase 2).
 */
object AssCodec {
    private val overrideTag = Regex("""\{[^}]*}""")
    private val time = Regex("""^\s*(\d+):(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?\s*$""")

    fun parse(input: String): List<SubtitleCue> {
        val lines = input.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var inEvents = false
        var fields: List<String> = DEFAULT_FIELDS
        val cues = mutableListOf<SubtitleCue>()
        lines.forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.startsWith("[")) {
                inEvents = line.equals("[Events]", ignoreCase = true)
                return@forEachIndexed
            }
            if (!inEvents) return@forEachIndexed
            val key = line.substringBefore(':', "").trim()
            val value = line.substringAfter(':', "").trimStart()
            when {
                key.equals("Format", ignoreCase = true) ->
                    fields = value.split(',').map { it.trim().lowercase() }
                key.equals("Dialogue", ignoreCase = true) -> {
                    // Text is the last field and may itself contain commas.
                    val parts = value.split(',', limit = fields.size)
                    if (parts.size < fields.size) throw SubtitleParseException("Dialogue has too few fields", index + 1)
                    val si = fields.indexOf("start")
                    val ei = fields.indexOf("end")
                    if (si < 0 || ei < 0) throw SubtitleParseException("Format line has no Start/End", index + 1)
                    val start = toUs(parts[si], index + 1)
                    val end = toUs(parts[ei], index + 1)
                    val text = cleanText(parts[fields.indexOf("text").takeIf { it >= 0 } ?: parts.lastIndex])
                    if (text.isNotBlank() && end > start) cues += SubtitleCue(start, end, text)
                }
            }
        }
        return cues.sortedBy { it.startUs }
    }

    /** A plain ASS file: one default style, one Dialogue line per cue ('\n' becomes `\N`). */
    fun serialize(cues: List<SubtitleCue>): String = buildString {
        append("[Script Info]\nScriptType: v4.00+\nPlayResX: 1920\nPlayResY: 1080\n\n")
        append("[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
        append("Style: Default,Arial,60,&H00FFFFFF,&H000000FF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,3,1,2,30,30,50,1\n\n")
        append("[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
        cues.forEach { c ->
            append("Dialogue: 0,${clock(c.startUs)},${clock(c.endUs)},Default,,0,0,0,,${c.text.replace("\n", "\\N")}\n")
        }
    }

    private fun clock(us: Long): String {
        val cs = us / 10_000
        return "%d:%02d:%02d.%02d".format(cs / 360_000, cs / 6_000 % 60, cs / 100 % 60, cs % 100)
    }

    internal fun cleanText(text: String): String =
        text.replace(overrideTag, "")
            .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            .lines().joinToString("\n") { it.trim() }.trim()

    private fun toUs(value: String, line: Int): Long {
        val g = time.matchEntire(value)?.groupValues ?: throw SubtitleParseException("Bad time '$value'", line)
        val fraction = g[4].padEnd(3, '0').toLong() // centiseconds in ASS; up to milliseconds accepted
        return ((g[1].toLong() * 3600 + g[2].toLong() * 60 + g[3].toLong()) * 1_000 + fraction) * 1_000
    }

    private val DEFAULT_FIELDS =
        listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
}
