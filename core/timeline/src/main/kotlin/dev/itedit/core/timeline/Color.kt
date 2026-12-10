package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** Color controls shown in the Color panel, with their ranges. 0 is neutral for every slider. */
@Serializable
enum class ColorControl(val label: String, val min: Float, val max: Float) {
    BRIGHTNESS("Brightness", -1f, 1f),
    CONTRAST("Contrast", -1f, 1f),
    SATURATION("Saturation", -1f, 1f),
    TEMPERATURE("Temperature", -1f, 1f),
    VIGNETTE("Vignette", 0f, 1f),
    // N-28: tone controls, rendered as a generated LUT (ColorGrade.toneLut).
    EXPOSURE("Exposure", -1f, 1f),
    HIGHLIGHTS("Highlights", -1f, 1f),
    SHADOWS("Shadows", -1f, 1f),
    WHITES("Whites", -1f, 1f),
    BLACKS("Blacks", -1f, 1f),
    TINT("Tint", -1f, 1f),
    VIBRANCE("Vibrance", -1f, 1f),
}

/** The 8 HSL colour bands (N-28), with their hue centre in degrees. */
enum class HslBand(val label: String, val hue: Float) {
    RED("Red", 0f), ORANGE("Orange", 30f), YELLOW("Yellow", 60f), GREEN("Green", 120f),
    AQUA("Aqua", 180f), BLUE("Blue", 240f), PURPLE("Purple", 270f), MAGENTA("Magenta", 300f),
}

/**
 * Per-clip color grade (P2-04): basic adjustments plus an optional 3D LUT by id ("asset:warm.cube" for the
 * bundled looks, "file:name.cube" for imported ones), blended in by [lutIntensity].
 */
@Serializable
data class ColorAdjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val vignette: Float = 0f,
    val lut: String? = null,
    val lutIntensity: Float = 1f,
    val exposure: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    /** HSL per band (N-28): 24 values, band-major (hue, saturation, luminance), each -1..1; empty = neutral. */
    val hsl: List<Float> = emptyList(),
    /** Tone curve (N-28): output levels at input 0.25, 0.5, 0.75 (0..1); empty = straight line. */
    val curve: List<Float> = emptyList(),
) {
    fun get(c: ColorControl): Float = when (c) {
        ColorControl.BRIGHTNESS -> brightness
        ColorControl.CONTRAST -> contrast
        ColorControl.SATURATION -> saturation
        ColorControl.TEMPERATURE -> temperature
        ColorControl.VIGNETTE -> vignette
        ColorControl.EXPOSURE -> exposure
        ColorControl.HIGHLIGHTS -> highlights
        ColorControl.SHADOWS -> shadows
        ColorControl.WHITES -> whites
        ColorControl.BLACKS -> blacks
        ColorControl.TINT -> tint
        ColorControl.VIBRANCE -> vibrance
    }

    fun with(c: ColorControl, v: Float): ColorAdjust {
        val x = v.coerceIn(c.min, c.max)
        return when (c) {
            ColorControl.BRIGHTNESS -> copy(brightness = x)
            ColorControl.CONTRAST -> copy(contrast = x)
            ColorControl.SATURATION -> copy(saturation = x)
            ColorControl.TEMPERATURE -> copy(temperature = x)
            ColorControl.VIGNETTE -> copy(vignette = x)
            ColorControl.EXPOSURE -> copy(exposure = x)
            ColorControl.HIGHLIGHTS -> copy(highlights = x)
            ColorControl.SHADOWS -> copy(shadows = x)
            ColorControl.WHITES -> copy(whites = x)
            ColorControl.BLACKS -> copy(blacks = x)
            ColorControl.TINT -> copy(tint = x)
            ColorControl.VIBRANCE -> copy(vibrance = x)
        }
    }

    /** Band [band]'s (hue, saturation, luminance) shift. */
    fun hslOf(band: HslBand): Triple<Float, Float, Float> {
        val i = band.ordinal * 3
        return if (hsl.size < 24) Triple(0f, 0f, 0f) else Triple(hsl[i], hsl[i + 1], hsl[i + 2])
    }

    fun withHsl(band: HslBand, h: Float, s: Float, l: Float): ColorAdjust {
        val next = (if (hsl.size < 24) List(24) { 0f } else hsl).toMutableList()
        val i = band.ordinal * 3
        next[i] = h.coerceIn(-1f, 1f); next[i + 1] = s.coerceIn(-1f, 1f); next[i + 2] = l.coerceIn(-1f, 1f)
        return copy(hsl = if (next.all { it == 0f }) emptyList() else next)
    }

    /** Curve output at 0.25 / 0.5 / 0.75. */
    fun curvePoint(i: Int): Float = curve.getOrNull(i) ?: (0.25f * (i + 1))

    fun withCurve(i: Int, v: Float): ColorAdjust {
        val next = List(3) { curvePoint(it) }.toMutableList()
        next[i] = v.coerceIn(0f, 1f)
        return copy(curve = if (next == listOf(0.25f, 0.5f, 0.75f)) emptyList() else next)
    }

    /** True when the brightness/contrast/saturation/temperature matrix is the identity. */
    val hasMatrix: Boolean get() = brightness != 0f || contrast != 0f || saturation != 0f || temperature != 0f

    val hasLut: Boolean get() = lut != null && lutIntensity > 0f

    /** True when any N-28 tone control, HSL band or curve point is set. */
    val hasTone: Boolean get() = exposure != 0f || highlights != 0f || shadows != 0f || whites != 0f || blacks != 0f ||
        tint != 0f || vibrance != 0f || hsl.any { it != 0f } || curve.isNotEmpty()

    val isIdentity: Boolean get() = !hasMatrix && !hasLut && vignette == 0f && !hasTone
}
