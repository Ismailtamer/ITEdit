package dev.itedit.core.subtitle

import kotlinx.serialization.Serializable

/**
 * One subtitle cue. Times are microseconds to match the timeline. Text may contain '\n'. [speaker] is a label such
 * as "Speaker 1" from auto captions; file codecs ignore it.
 */
@Serializable
data class SubtitleCue(
    val startUs: Long,
    val endUs: Long,
    val text: String,
    val speaker: String? = null,
)

class SubtitleParseException(message: String, val line: Int) : IllegalArgumentException("Line $line: $message")
