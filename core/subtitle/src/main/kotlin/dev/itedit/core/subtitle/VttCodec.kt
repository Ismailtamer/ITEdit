package dev.itedit.core.subtitle

/**
 * Minimal WebVTT writer + reader (cue timings and text only; styling blocks are ignored on input).
 * Full VTT/ASS styling support is a Phase 2 task.
 */
object VttCodec {
    private val timing = Regex(
        """^\s*(?:(\d{1,3}):)?(\d{1,2}):(\d{1,2})\.(\d{1,3})\s*-->\s*(?:(\d{1,3}):)?(\d{1,2}):(\d{1,2})\.(\d{1,3}).*$""",
    )

    fun parse(input: String): List<SubtitleCue> {
        val blocks = input.removePrefix("﻿").replace("\r\n", "\n").split(Regex("\n{2,}"))
        val cues = mutableListOf<SubtitleCue>()
        for (block in blocks) {
            val lines = block.split('\n').filter { it.isNotEmpty() }
            val tIdx = lines.indexOfFirst { timing.matches(it) }
            if (tIdx < 0) continue // WEBVTT header, NOTE, STYLE, REGION blocks
            val g = timing.matchEntire(lines[tIdx])!!.groupValues
            cues += SubtitleCue(
                startUs = toUs(g[1], g[2], g[3], g[4]),
                endUs = toUs(g[5], g[6], g[7], g[8]),
                text = lines.drop(tIdx + 1).joinToString("\n"),
            )
        }
        return cues
    }

    fun serialize(cues: List<SubtitleCue>): String = buildString {
        append("WEBVTT\n")
        cues.forEach { cue ->
            append('\n')
            append(SrtCodec.format(cue.startUs, '.')).append(" --> ").append(SrtCodec.format(cue.endUs, '.')).append('\n')
            append(cue.text).append('\n')
        }
    }

    private fun toUs(h: String, m: String, s: String, frac: String): Long {
        val hours = if (h.isEmpty()) 0L else h.toLong()
        return ((hours * 3_600 + m.toLong() * 60 + s.toLong()) * 1_000 + frac.padEnd(3, '0').toLong()) * 1_000
    }
}
