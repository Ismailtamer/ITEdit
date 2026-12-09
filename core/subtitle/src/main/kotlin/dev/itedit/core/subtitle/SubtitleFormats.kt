package dev.itedit.core.subtitle

/** Picks the reader for a subtitle file by extension, falling back to sniffing the content. */
object SubtitleFormats {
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
        val head = text.removePrefix("﻿").trimStart().take(64)
        return when {
            head.startsWith("WEBVTT") -> VttCodec.parse(text)
            head.startsWith("[Script Info]", ignoreCase = true) -> AssCodec.parse(text)
            else -> SrtCodec.parse(text)
        }
    }
}
