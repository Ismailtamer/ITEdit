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
    SHARPEN("Sharpen"),
    FADE("Fade"),
    BORDER("Border"),
    FLIP_H("Flip horizontal"),
    FLIP_V("Flip vertical"),
    MOTION_BLUR("Motion blur"),
    ZOOM_BLUR("Zoom blur"),
    SKIN_SMOOTH("Smooth skin"),
    SOFT_GLOW("Soft glow"),
    RELIGHT_LEFT("Light from left"),
    RELIGHT_RIGHT("Light from right"),
    RELIGHT_TOP("Light from above"),
    RELIGHT_FILL("Fill light"),
    VIGNETTE("Vignette"),
    SEPIA("Sepia"),
    WARM("Warm tone"),
    COOL("Cool tone"),
    TEAL_ORANGE("Teal & orange"),
    POSTERIZE("Posterize"),
    SCANLINES("Scanlines"),
    VHS("VHS tape"),
    WAVE("Wave"),
    FISHEYE("Fisheye"),
    QUAD_MIRROR("Quad mirror"),
    EDGES("Neon edges"),
    NIGHT_VISION("Night vision"),
}

/** One entry of a clip's effect stack (P2-14): applied top to bottom; the same kind may appear twice. */
@Serializable
data class ClipEffect(val kind: EffectKind, val intensity: Float = 0.6f, val enabled: Boolean = true) {
    init {
        require(intensity in 0f..1f) { "Effect intensity $intensity out of range" }
    }
}
