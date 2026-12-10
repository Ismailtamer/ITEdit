package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * A box or oval to clean up (P3-08b), in the clip's upright source frame: [x], [y] top-left and [w], [h] as
 * fractions of the frame width and height (y down).
 */
@Serializable
data class EraseArea(val x: Float, val y: Float, val w: Float, val h: Float, val oval: Boolean = false) {
    init {
        require(w > 0f && h > 0f) { "Erase area must have a size" }
    }
}

/** A brushed line (P3-08b): points as x, y pairs (fractions of the frame), [radius] as a fraction of the frame height. */
@Serializable
data class EraseStroke(val points: List<Float>, val radius: Float) {
    init {
        require(points.size >= 2 && points.size % 2 == 0) { "A stroke needs x, y pairs" }
        require(radius > 0f) { "Brush size must be positive" }
    }
}

/**
 * Text and watermark removal (P3-08b): the marked areas are filled from the picture around them on every frame,
 * live in preview and export. Non-destructive: the source file is never touched. [feather] softens the edge,
 * as a fraction of the frame height.
 */
@Serializable
data class Erase(
    val areas: List<EraseArea> = emptyList(),
    val strokes: List<EraseStroke> = emptyList(),
    val feather: Float = 0.008f,
) {
    val isEmpty: Boolean get() = areas.isEmpty() && strokes.isEmpty()
}
