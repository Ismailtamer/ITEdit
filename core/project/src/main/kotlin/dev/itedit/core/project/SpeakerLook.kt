package dev.itedit.core.project

import kotlinx.serialization.Serializable

/** What one speaker's captions change from the track style: colour, size and upper case. Null/1 keeps the track's. */
@Serializable
data class SpeakerLook(val color: Int? = null, val sizeScale: Float = 1f, val uppercase: Boolean? = null) {
    val isDefault get() = color == null && sizeScale == 1f && uppercase == null

    fun applyTo(style: SubtitleStyle): SubtitleStyle = style.copy(
        color = color ?: style.color,
        sizeFraction = style.sizeFraction * sizeScale,
        uppercase = uppercase ?: style.uppercase,
    )
}
