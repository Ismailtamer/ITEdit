package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** How an extra mask (N-30) combines with the masks before it. */
enum class MaskOp(val label: String) { ADD("Add"), SUBTRACT("Subtract"), INTERSECT("Intersect") }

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
    /** Grows (+) or shrinks (-) the shape's edge, in frame heights (N-30). */
    val expand: Float = 0f,
    /** For extra masks (N-30): how this one combines with the masks before it. Ignored on the first mask. */
    val op: MaskOp = MaskOp.ADD,
) {
    init {
        require(width > 0f && height > 0f) { "Mask size must be positive" }
        require(feather in 0f..1f && roundness in 0f..1f) { "Mask value out of range" }
        require(expand in -MAX_EXPAND..MAX_EXPAND) { "Mask expansion out of range" }
    }

    companion object {
        const val MAX_EXPAND = 0.5f
        /** Extra masks a clip may stack on top of its first one. */
        const val MAX_EXTRA = 3
    }
}
