package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * All timeline positions are Long microseconds (the same unit Media3 uses).
 * Frame and audio-sample conversions go through exact rational math so that
 * repeated edits never accumulate rounding drift.
 */
const val US_PER_SECOND: Long = 1_000_000L

/** A frame rate expressed as a rational (e.g. 30000/1001 for 29.97 fps). */
@Serializable
data class FrameRate(val numerator: Int, val denominator: Int = 1) {
    init {
        require(numerator > 0 && denominator > 0) { "Frame rate must be positive: $numerator/$denominator" }
    }

    val fps: Double get() = numerator.toDouble() / denominator

    /**
     * Index of the frame that is showing at [timeUs]: the last frame whose (rounded) start is at or before it.
     * Frame starts are rounded to the nearest µs, so a plain floor would put e.g. 29.97 fps frame 2 (66733 µs,
     * rounded down) back on frame 1, and nudges or snaps there would not move.
     */
    fun frameAt(timeUs: Long): Long {
        val n = Math.floorDiv(timeUs * numerator, US_PER_SECOND * denominator)
        return if (timeOfFrame(n + 1) <= timeUs) n + 1 else n
    }

    /** Start time of [frame], rounded to the nearest microsecond. */
    fun timeOfFrame(frame: Long): Long = roundDiv(frame * denominator * US_PER_SECOND, numerator.toLong())

    /** Snap [timeUs] to the start of the frame that contains it. */
    fun snap(timeUs: Long): Long = timeOfFrame(frameAt(timeUs))

    /** Duration of exactly one frame, rounded to the nearest microsecond. */
    val frameDurationUs: Long get() = roundDiv(denominator * US_PER_SECOND, numerator.toLong())

    companion object {
        val FPS_24 = FrameRate(24)
        val FPS_25 = FrameRate(25)
        val FPS_30 = FrameRate(30)
        val FPS_60 = FrameRate(60)
        val NTSC_29_97 = FrameRate(30_000, 1_001)
        val NTSC_59_94 = FrameRate(60_000, 1_001)
    }
}

/** Convert microseconds to an audio sample index (floor) for [sampleRate] Hz. */
fun usToSamples(timeUs: Long, sampleRate: Int): Long = Math.floorDiv(timeUs * sampleRate, US_PER_SECOND)

/** Convert an audio sample index to microseconds (nearest). */
fun samplesToUs(samples: Long, sampleRate: Int): Long = roundDiv(samples * US_PER_SECOND, sampleRate.toLong())

private fun roundDiv(a: Long, b: Long): Long = Math.floorDiv(a + b / 2, b)
