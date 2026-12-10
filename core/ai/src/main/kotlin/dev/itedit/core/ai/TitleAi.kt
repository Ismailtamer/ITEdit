package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue

/**
 * Title ideas from the captions (P3-03). The AI only proposes short lines; the user picks which ones become
 * normal, editable title layers. Nothing is applied without a tap.
 */
object TitleAi {

    /** Transcript sent at most, so the request fits free-tier input limits. */
    const val MAX_TRANSCRIPT_CHARS = 12_000
    const val MAX_TITLE_CHARS = 60
    private val NUMBER = Regex("""^\s*(?:\d+\s*[|:.)\]-]|[-*•])\s*""")

    fun request(cues: List<SubtitleCue>, count: Int = 6): AiRequest {
        val system = "You write on-screen titles for short videos. Read the transcript and suggest $count different " +
            "titles: punchy hooks, under 8 words each, in the transcript's language, no hashtags, no emoji unless " +
            "they fit. Reply with one title per line as \"number| title\" and nothing else."
        val transcript = cues.joinToString(" ") { it.text.replace('\n', ' ').trim() }.take(MAX_TRANSCRIPT_CHARS)
        return AiRequest(system, "Transcript:\n$transcript")
    }

    /** Ideas from a reply: numbering, bullets and quotes stripped, duplicates and over-long lines dropped. */
    fun parse(reply: String): List<String> = reply.lineSequence()
        .map { NUMBER.replace(it, "").trim().trim('"', '“', '”', '\'', '*').trim() }
        .filter { it.isNotEmpty() && it.length <= MAX_TITLE_CHARS && !it.endsWith(':') }
        .distinctBy { it.lowercase() }
        .toList()
}
