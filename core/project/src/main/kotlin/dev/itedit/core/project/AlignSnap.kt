package dev.itedit.core.project

import kotlin.math.abs

/** Snapping of a dragged box to guide lines on one axis (fractions of the frame, 0..1). */
object AlignSnap {
    /** [delta] to add to the centre, and the [line] that was matched (null when nothing is close enough). */
    data class Hit(val delta: Float, val line: Float?)

    /**
     * Moves a box centred on [center] with half size [half] so its left, middle or right matches the nearest of
     * [lines] within [threshold]. The frame centre (0.5) is always a candidate.
     */
    fun snap(center: Float, half: Float, lines: List<Float>, threshold: Float): Hit {
        var best = Hit(0f, null)
        var bestDist = threshold
        for (line in lines + 0.5f) for (edge in floatArrayOf(-half, 0f, half)) {
            val d = line - (center + edge)
            if (abs(d) <= bestDist) { bestDist = abs(d); best = Hit(d, line) }
        }
        return best
    }
}
