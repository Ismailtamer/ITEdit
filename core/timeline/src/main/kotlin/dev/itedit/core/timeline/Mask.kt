package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

enum class MaskShape(val label: String) { LINEAR("Linear"), MIRROR("Mirror"), CIRCLE("Circle"), RECT("Rectangle"), HEART("Heart"), STAR("Star") }

/**
 * Per-clip shape mask (P2-12), in the clip's own frame (after crop), so it moves with the clip.
 * [centerX]/[centerY] are 0..1 of the frame (y down). [width]/[height] are in frame heights, so equal values
 * give a round circle on any aspect. [rotation] in degrees, [feather] softens the edge, [roundness] rounds
 * rectangle corners, [invert] keeps the outside. Outside the mask: transparent on layers, black on the main track.
 */
@Serializable
data class Mask(
    val shape: MaskShape = MaskShape.CIRCLE,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val width: Float = 0.6f,
    val height: Float = 0.6f,
    val rotation: Float = 0f,
    val feather: Float = 0.1f,
    val roundness: Float = 0f,
    val invert: Boolean = false,
) {
    init {
        require(width > 0f && height > 0f) { "Mask size must be positive" }
        require(feather in 0f..1f && roundness in 0f..1f) { "Mask value out of range" }
    }
}
