package dev.itedit.core.project

import kotlinx.serialization.Serializable

/** How simultaneous visible subtitle tracks are arranged on screen. */
@Serializable
enum class BilingualMode {
    /** Only one subtitle track (the primary unmuted track) is shown. */
    SINGLE,

    /** Track 2 (translated/upper) stacks cleanly above Track 1 (primary/bottom) with no overlap. */
    STACKED_BOTTOM,

    /** Track 1 stays at the bottom and Track 2 sits centered near the top of the frame. */
    SPLIT_TOP_BOTTOM,
}

/** Pure pixel-layout math for positioning a secondary caption layer relative to the primary layer. */
object BilingualLayout {
    const val DEFAULT_GAP_FRACTION = 0.015f
    const val SPLIT_TOP_Y = 0.14f
    const val MIN_MARGIN_FRACTION = 0.04f

    /**
     * Resolves the vertical top pixel coordinate of the secondary caption block inside a frame of height [frameHeightPx].
     *
     * - [BilingualMode.STACKED_BOTTOM]: places the secondary block's bottom at `primaryBoxTopPx - gapPx`, clamped to
     *   `[frameHeightPx * MIN_MARGIN_FRACTION, (frameHeightPx - secondaryHeightPx).coerceAtLeast(0f)]`.
     * - [BilingualMode.SPLIT_TOP_BOTTOM]: centers the secondary block at `frameHeightPx * SPLIT_TOP_Y`, clamped to
     *   `[frameHeightPx * MIN_MARGIN_FRACTION, (frameHeightPx - secondaryHeightPx).coerceAtLeast(0f)]`.
     * - [BilingualMode.SINGLE]: centers at `secondaryDefaultY * frameHeightPx`, clamped within the frame.
     */
    fun resolveTopY(
        primaryBoxTopPx: Float,
        secondaryHeightPx: Float,
        frameHeightPx: Int,
        mode: BilingualMode,
        secondaryDefaultY: Float,
        gapPx: Float,
    ): Float {
        val maxTop = (frameHeightPx - secondaryHeightPx).coerceAtLeast(0f)
        val minTop = (frameHeightPx * MIN_MARGIN_FRACTION).coerceAtMost(maxTop)
        return when (mode) {
            BilingualMode.STACKED_BOTTOM ->
                (primaryBoxTopPx - gapPx - secondaryHeightPx).coerceIn(minTop, maxTop)
            BilingualMode.SPLIT_TOP_BOTTOM ->
                (frameHeightPx * SPLIT_TOP_Y - secondaryHeightPx / 2f).coerceIn(minTop, maxTop)
            BilingualMode.SINGLE ->
                (secondaryDefaultY * frameHeightPx - secondaryHeightPx / 2f).coerceIn(0f, maxTop)
        }
    }
}
