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

/** Where a tracked watermark is at [sourceUs]: [dx], [dy] are how far it moved from where it was drawn (fractions of the frame, y down). */
@Serializable
data class EraseKey(val sourceUs: Long, val dx: Float, val dy: Float)

/**
 * Text and watermark removal (P3-08b): the marked areas are filled from the picture around them on every frame,
 * live in preview and export. Non-destructive: the source file is never touched. [feather] softens the edge,
 * as a fraction of the frame height.
 *
 * A moving watermark (P3-08c): [track] holds how far the marked areas drift from where they were drawn, at the
 * source frame [trackOriginUs], so the fill follows them.
 *
 * AI fill (P3-08c): [patch] names a picture in app storage `files/erase/<patch>.png` (the frame with the marked areas
 * rebuilt by the inpainting model). It is used instead of the ray fill while nothing is tracked, so it suits photos
 * and still shots; without the file the ray fill runs.
 */
@Serializable
data class Erase(
    val areas: List<EraseArea> = emptyList(),
    val strokes: List<EraseStroke> = emptyList(),
    val feather: Float = 0.008f,
    val track: List<EraseKey> = emptyList(),
    val trackOriginUs: Long = 0L,
    val patch: String? = null,
    /** Object erase: the AI object mattes (as for a cutout) that mark what to remove on every frame. Used with the ray fill. */
    val matteId: String? = null,
) {
    val isEmpty: Boolean get() = areas.isEmpty() && strokes.isEmpty() && matteId == null

    /** Drift (dx, dy) of the marked areas at [sourceUs]: linear between keys, held before the first and after the last. */
    fun offsetAt(sourceUs: Long): Pair<Float, Float> {
        if (track.isEmpty()) return 0f to 0f
        val i = track.indexOfFirst { it.sourceUs >= sourceUs }
        if (i == 0) return track[0].dx to track[0].dy
        if (i < 0) return track.last().let { it.dx to it.dy }
        val a = track[i - 1]; val b = track[i]
        val t = (sourceUs - a.sourceUs).toFloat() / (b.sourceUs - a.sourceUs).coerceAtLeast(1)
        return (a.dx + (b.dx - a.dx) * t) to (a.dy + (b.dy - a.dy) * t)
    }
}
