package dev.itedit.core.subtitle

/** Picks the reader for a subtitle file by extension, falling back to sniffing the content. */
object SubtitleFormats {
    private val assSection = Regex("""^\[(Script Info|Events|V4\+? Styles)]""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val sbvTiming = Regex("""^\d+:\d{1,2}:\d{1,2}\.\d{1,3},\d+:\d{1,2}:\d{1,2}\.\d{1,3}$""")

    /** Extensions ITEdit can import as captions. */
    val EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sbv")

    /** Extensions captions can be exported as, with the MIME type to hand the file picker. */
    val EXPORTS = listOf("srt" to "application/x-subrip", "vtt" to "text/vtt", "sbv" to "application/octet-stream", "ass" to "application/octet-stream", "txt" to "text/plain")

    /** File text for [cues] in the format of [extension] (srt, vtt, sbv, ass, txt = just the lines of text). */
    fun serialize(extension: String, cues: List<SubtitleCue>): String = when (extension.lowercase()) {
        "vtt" -> VttCodec.serialize(cues)
        "sbv" -> SbvCodec.serialize(cues)
        "ass" -> AssCodec.serialize(cues)
        "txt" -> cues.joinToString("\n") { it.text }
        else -> SrtCodec.serialize(cues)
    }

    /**
     * Bilingual SRT export: keeps [primary] cue timings and stacks any overlapping [secondary] text
     * right above it (plus any unmatched [secondary] cues), separated by a single newline.
     */
    fun serializeBilingualSrt(primary: List<SubtitleCue>, secondary: List<SubtitleCue>): String {
        val sortedPri = primary.sortedBy { it.startUs }
        val sortedSec = secondary.sortedBy { it.startUs }
        val usedSec = BooleanArray(sortedSec.size)
        val merged = ArrayList<SubtitleCue>(sortedPri.size + sortedSec.size)
        for (p in sortedPri) {
            val secText = sortedSec.indices
                .filter { i -> sortedSec[i].startUs < p.endUs && p.startUs < sortedSec[i].endUs }
                .onEach { usedSec[it] = true }
                .joinToString(" ") { sortedSec[it].text.trim() }
            val text = if (secText.isBlank()) p.text else "$secText\n${p.text}"
            merged += SubtitleCue(p.startUs, p.endUs, text)
        }
        for (i in sortedSec.indices) {
            if (!usedSec[i]) merged += sortedSec[i]
        }
        return SrtCodec.serialize(merged.sortedBy { it.startUs })
    }

    /**
     * Bilingual ASS v4+ export: writes separate `Primary` (bottom) and `Secondary` (stacked above)
     * styles so desktop players (VLC, MPV, Aegisub) render both languages cleanly without overlap.
     */
    fun serializeBilingualAss(primary: List<SubtitleCue>, secondary: List<SubtitleCue>): String {
        val sb = StringBuilder()
        sb.appendLine("[Script Info]")
        sb.appendLine("ScriptType: v4.00+")
        sb.appendLine("PlayResX: 1920")
        sb.appendLine("PlayResY: 1080")
        sb.appendLine()
        sb.appendLine("[V4+ Styles]")
        sb.appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
        sb.appendLine("Style: Primary,Arial,52,&H00FFFFFF,&H0000FFFF,&H00000000,&H80000000,1,0,0,0,100,100,0,0,1,3,1,2,80,80,60,1")
        sb.appendLine("Style: Secondary,Arial,46,&H00E8E8E8,&H0000FFFF,&H00000000,&H80000000,1,0,0,0,100,100,0,0,1,3,1,2,80,80,140,1")
        sb.appendLine()
        sb.appendLine("[Events]")
        sb.appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        fun fmtAssTime(us: Long): String {
            val cs = (us.coerceAtLeast(0L) / 10_000L)
            val h = cs / 360_000L
            val m = (cs / 6_000L) % 60L
            val s = (cs / 100L) % 60L
            val c = cs % 100L
            return "%d:%02d:%02d.%02d".format(h, m, s, c)
        }
        fun esc(t: String) = t.replace("\r\n", "\\N").replace("\n", "\\N")
        for (c in primary.sortedBy { it.startUs }) {
            sb.appendLine("Dialogue: 0,${fmtAssTime(c.startUs)},${fmtAssTime(c.endUs)},Primary,,0,0,0,,${esc(c.text)}")
        }
        for (c in secondary.sortedBy { it.startUs }) {
            sb.appendLine("Dialogue: 1,${fmtAssTime(c.startUs)},${fmtAssTime(c.endUs)},Secondary,,0,0,0,,${esc(c.text)}")
        }
        return sb.toString()
    }

    fun parse(fileName: String, text: String): List<SubtitleCue> =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "vtt" -> VttCodec.parse(text)
            "ass", "ssa" -> AssCodec.parse(text)
            "sbv" -> SbvCodec.parse(text)
            "srt" -> SrtCodec.parse(text)
            else -> sniff(text)
        }

    private fun sniff(text: String): List<SubtitleCue> {
        val body = text.removePrefix("﻿").trimStart()
        return when {
            body.startsWith("WEBVTT") -> VttCodec.parse(text)
            assSection.containsMatchIn(body.take(4_096)) -> AssCodec.parse(text)
            sbvTiming.matches(body.lineSequence().first().trim()) -> SbvCodec.parse(text)
            else -> SrtCodec.parse(text)
        }
    }
}
