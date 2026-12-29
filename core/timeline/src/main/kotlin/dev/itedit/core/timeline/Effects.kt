package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

private val WHITE = 0xFFFFFFFF.toInt()

/** The adjustments an effect can offer besides strength; [EffectKind.params] says which ones it has. */
enum class FxParam(val label: String) { SPEED("Speed"), SIZE("Size"), ANGLE("Direction"), COLOR("Colour") }

/** Video effects a clip can carry (P2-10). Each has one intensity control, 0..1. */
@Serializable
enum class EffectKind(val label: String, val params: Set<FxParam> = emptySet(), val defaultColor: Int = WHITE) {
    BLUR("Blur", setOf(FxParam.SIZE)),
    SHAKE("Shake", setOf(FxParam.SPEED)),
    ZOOM_PULSE("Zoom pulse", setOf(FxParam.SPEED)),
    FLASH("Flash", setOf(FxParam.SPEED, FxParam.COLOR)),
    GLITCH("Glitch", setOf(FxParam.SPEED)),
    RGB_SPLIT("RGB split", setOf(FxParam.SPEED, FxParam.ANGLE)),
    GRAIN("Film grain", setOf(FxParam.SPEED)),
    PIXELATE("Pixelate", setOf(FxParam.SIZE)),
    MIRROR("Mirror"),
    BLACK_WHITE("B&W"),
    INVERT("Invert"),
    SHARPEN("Sharpen"),
    FADE("Fade", setOf(FxParam.COLOR), 0xFFCCCCCC.toInt()),
    BORDER("Border", setOf(FxParam.SIZE, FxParam.COLOR)),
    FLIP_H("Flip horizontal"),
    FLIP_V("Flip vertical"),
    MOTION_BLUR("Motion blur", setOf(FxParam.SIZE, FxParam.ANGLE)),
    ZOOM_BLUR("Zoom blur"),
    SKIN_SMOOTH("Smooth skin"),
    SOFT_GLOW("Soft glow", setOf(FxParam.SIZE, FxParam.COLOR)),
    RELIGHT_LEFT("Light from left"),
    RELIGHT_RIGHT("Light from right"),
    RELIGHT_TOP("Light from above"),
    RELIGHT_FILL("Fill light"),
    VIGNETTE("Vignette", setOf(FxParam.SIZE, FxParam.COLOR), 0xFF000000.toInt()),
    SEPIA("Sepia"),
    WARM("Warm tone"),
    COOL("Cool tone"),
    TEAL_ORANGE("Teal & orange"),
    POSTERIZE("Posterize"),
    SCANLINES("Scanlines"),
    VHS("VHS tape", setOf(FxParam.SPEED)),
    WAVE("Wave", setOf(FxParam.SPEED, FxParam.SIZE)),
    FISHEYE("Fisheye"),
    QUAD_MIRROR("Quad mirror"),
    EDGES("Neon edges", setOf(FxParam.COLOR), 0xFF33E6FF.toInt()),
    NIGHT_VISION("Night vision", setOf(FxParam.COLOR), 0xFF1AFF33.toInt()),

    /** An imported community shader; [ClipEffect.pack] says which one and [ClipEffect.args] holds its own sliders. */
    CUSTOM("Community effect", setOf(FxParam.SPEED)),
}

/**
 * One entry of a clip's effect stack (P2-14): applied top to bottom; the same kind may appear twice. Besides
 * [intensity], an effect may offer [speed] (x, 1 = normal), [size] (0..1, 0.5 = normal), [angle] (degrees) and
 * [color] (0 = the effect's own, else ARGB); see [EffectKind.params]. Defaults reproduce the original look.
 */
@Serializable
data class ClipEffect(
    val kind: EffectKind,
    val intensity: Float = 0.6f,
    val enabled: Boolean = true,
    val speed: Float = 1f,
    val size: Float = 0.5f,
    val angle: Float = 0f,
    val color: Int = 0,
    val pack: String = "",
    val args: List<Float> = emptyList(),
) {
    init {
        require(intensity in 0f..1f) { "Effect intensity $intensity out of range" }
        require(speed in 0.1f..5f && size in 0f..1f && angle in -360f..360f) { "Effect setting out of range" }
        require(args.size <= 4 && args.all { it in 0f..1f }) { "Effect slider out of range" }
    }

    /** Size as a multiplier: 1 at the default slider position, 0 to 2 over the slider. */
    val sizeFactor: Float get() = size * 2f

    /** The colour in use as 0..1 red, green, blue. */
    val rgb: FloatArray get() = (if (color == 0) kind.defaultColor else color).let {
        floatArrayOf((it shr 16 and 0xFF) / 255f, (it shr 8 and 0xFF) / 255f, (it and 0xFF) / 255f)
    }
}
