package dev.itedit.core.subtitle

/** One subtitle cue. Times are microseconds to match the timeline. Text may contain '\n'. */
data class SubtitleCue(
    val startUs: Long,
    val endUs: Long,
    val text: String,
)

class SubtitleParseException(message: String, val line: Int) : IllegalArgumentException("Line $line: $message")
