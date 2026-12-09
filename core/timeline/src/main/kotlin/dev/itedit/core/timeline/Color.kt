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
) {
    fun get(c: ColorControl): Float = when (c) {
        ColorControl.BRIGHTNESS -> brightness
        ColorControl.CONTRAST -> contrast
        ColorControl.SATURATION -> saturation
        ColorControl.TEMPERATURE -> temperature
        ColorControl.VIGNETTE -> vignette
    }

    fun with(c: ColorControl, v: Float): ColorAdjust {
        val x = v.coerceIn(c.min, c.max)
        return when (c) {
            ColorControl.BRIGHTNESS -> copy(brightness = x)
            ColorControl.CONTRAST -> copy(contrast = x)
            ColorControl.SATURATION -> copy(saturation = x)
            ColorControl.TEMPERATURE -> copy(temperature = x)
            ColorControl.VIGNETTE -> copy(vignette = x)
        }
    }

    /** True when the brightness/contrast/saturation/temperature matrix is the identity. */
    val hasMatrix: Boolean get() = brightness != 0f || contrast != 0f || saturation != 0f || temperature != 0f

    val hasLut: Boolean get() = lut != null && lutIntensity > 0f

    val isIdentity: Boolean get() = !hasMatrix && !hasLut && vignette == 0f
}
