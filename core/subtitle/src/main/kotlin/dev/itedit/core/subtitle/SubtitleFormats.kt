package dev.itedit.core.subtitle

/** Picks the reader for a subtitle file by extension, falling back to sniffing the content. */
object SubtitleFormats {
    private val assSection = Regex("""^\[(Script Info|Events|V4\+? Styles)]""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val sbvTiming = Regex("""^\d+:\d{1,2}:\d{1,2}\.\d{1,3},\d+:\d{1,2}:\d{1,2}\.\d{1,3}$""")

    /** Extensions ITEdit can import as captions. */
    val EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sbv")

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
