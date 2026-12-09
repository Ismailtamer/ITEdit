package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * Fractions of the source frame cut from each side (P2-05), applied before fit/fill and transforms.
 * Each side is at most [MAX_SIDE] and at least [MIN_KEEP] of the frame always remains.
 */
@Serializable
data class Crop(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    init {
        require(listOf(left, top, right, bottom).all { it in 0f..MAX_SIDE }) { "Crop side out of range" }
        require(1f - left - right >= MIN_KEEP - 1e-4f && 1f - top - bottom >= MIN_KEEP - 1e-4f) { "Crop too tight" }
    }

    val isNone: Boolean get() = left == 0f && top == 0f && right == 0f && bottom == 0f

    /** Width / height of the kept region for a source of [sourceAspect]. */
    fun aspect(sourceAspect: Float): Float = sourceAspect * (1f - left - right) / (1f - top - bottom)

    companion object {
        const val MAX_SIDE = 0.9f
        const val MIN_KEEP = 0.1f

        /** Largest centered crop with output aspect [ratio] from a source of [sourceAspect] (width / height). */
        fun centered(ratio: Float, sourceAspect: Float): Crop =
            if (ratio < sourceAspect) {
                val side = (1f - ratio / sourceAspect) / 2f
                Crop(left = side, right = side)
            } else {
                val side = (1f - sourceAspect / ratio) / 2f
                Crop(top = side, bottom = side)
            }

        /** Builds a crop clamping each side and keeping at least [MIN_KEEP] per axis (UI sliders). */
        fun clamped(left: Float, top: Float, right: Float, bottom: Float): Crop {
            fun axis(a: Float, b: Float): Pair<Float, Float> {
                val x = a.coerceIn(0f, MAX_SIDE)
                val y = b.coerceIn(0f, MAX_SIDE)
                val over = x + y - (1f - MIN_KEEP)
                return if (over <= 0f) x to y else (x - over / 2f).coerceAtLeast(0f) to (y - over / 2f).coerceAtLeast(0f)
            }
            val (l, r) = axis(left, right)
            val (t, b) = axis(top, bottom)
            return Crop(l, t, r, b)
        }
    }
}
