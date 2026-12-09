package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** Video effects a clip can carry (P2-10). Each has one intensity control, 0..1. */
@Serializable
enum class EffectKind(val label: String) {
    BLUR("Blur"),
    SHAKE("Shake"),
    ZOOM_PULSE("Zoom pulse"),
    FLASH("Flash"),
    GLITCH("Glitch"),
    RGB_SPLIT("RGB split"),
    GRAIN("Film grain"),
    PIXELATE("Pixelate"),
    MIRROR("Mirror"),
    BLACK_WHITE("B&W"),
    INVERT("Invert"),
}

@Serializable
data class ClipEffect(val kind: EffectKind, val intensity: Float = 0.6f) {
    init {
        require(intensity in 0f..1f) { "Effect intensity $intensity out of range" }
    }
}
