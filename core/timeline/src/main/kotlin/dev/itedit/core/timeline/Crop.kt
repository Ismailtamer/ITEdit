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

    /**
     * Crop after dragging [handle] by ([dx], [dy]) as fractions of the source width and height (P2-05c handles).
     * Edges and corners move only their own sides and stop at [MIN_KEEP]; [CropHandle.MOVE] slides the kept
     * region without resizing it.
     */
    fun dragged(handle: CropHandle, dx: Float, dy: Float): Crop {
        fun near(side: Float, other: Float, d: Float) = (side + d).coerceIn(0f, minOf(MAX_SIDE, 1f - MIN_KEEP - other))
        fun far(side: Float, other: Float, d: Float) = (side - d).coerceIn(0f, minOf(MAX_SIDE, 1f - MIN_KEEP - other))
        if (handle == CropHandle.MOVE) {
            val mx = dx.coerceIn(-left, right)
            val my = dy.coerceIn(-top, bottom)
            return Crop(left + mx, top + my, right - mx, bottom - my)
        }
        val l = if (handle.left) near(left, right, dx) else left
        val r = if (handle.right) far(right, left, dx) else right
        val t = if (handle.top) near(top, bottom, dy) else top
        val b = if (handle.bottom) far(bottom, top, dy) else bottom
        return Crop(l, t, r, b)
    }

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

/** Grab points of the on-screen crop box. */
enum class CropHandle(val left: Boolean, val top: Boolean, val right: Boolean, val bottom: Boolean) {
    MOVE(false, false, false, false),
    LEFT(true, false, false, false),
    TOP(false, true, false, false),
    RIGHT(false, false, true, false),
    BOTTOM(false, false, false, true),
    TOP_LEFT(true, true, false, false),
    TOP_RIGHT(false, true, true, false),
    BOTTOM_LEFT(true, false, false, true),
    BOTTOM_RIGHT(false, false, true, true),
    ;

    companion object {
        /**
         * Handle under ([x], [y]) in source fractions for [crop], within [slop] of a corner or edge; MOVE inside
         * the box; null outside it.
         */
        fun at(crop: Crop, x: Float, y: Float, slop: Float): CropHandle? {
            val l = crop.left
            val r = 1f - crop.right
            val t = crop.top
            val b = 1f - crop.bottom
            if (x < l - slop || x > r + slop || y < t - slop || y > b + slop) return null
            val nl = kotlin.math.abs(x - l) <= slop
            val nr = kotlin.math.abs(x - r) <= slop
            val nt = kotlin.math.abs(y - t) <= slop
            val nb = kotlin.math.abs(y - b) <= slop
            return when {
                nt && nl -> TOP_LEFT
                nt && nr -> TOP_RIGHT
                nb && nl -> BOTTOM_LEFT
                nb && nr -> BOTTOM_RIGHT
                nl -> LEFT
                nr -> RIGHT
                nt -> TOP
                nb -> BOTTOM
                x in l..r && y in t..b -> MOVE
                else -> null
            }
        }
    }
}
