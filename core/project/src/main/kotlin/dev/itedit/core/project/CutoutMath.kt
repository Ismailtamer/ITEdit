package dev.itedit.core.project

import dev.itedit.core.timeline.Cutout
import kotlin.math.roundToInt

/** Pure rules behind AI background removal (N-09); the GPU shader and the editor preview both follow them. */
object CutoutMath {
    /** The subject matte is sampled in time: [index] is the earlier sample, [frac] the way to the next one. */
    data class At(val index: Int, val frac: Float)

    /** Which matte samples surround [sourceUs]; clamped to the first and last sample. */
    fun frameAt(sourceUs: Long, startUs: Long, stepUs: Long, count: Int): At {
        require(count >= 1 && stepUs > 0) { "Empty matte" }
        val pos = (sourceUs - startUs).toDouble() / stepUs
        if (pos <= 0.0) return At(0, 0f)
        if (pos >= count - 1) return At(count - 1, 0f)
        val i = pos.toInt()
        return At(i, (pos - i).toFloat())
    }

    /** Steps for [count] samples in one clip: about 8 per second, never more than [maxSamples] in total. */
    fun stepUs(durationUs: Long, maxSamples: Int = 400): Long = maxOf(125_000L, durationUs / maxSamples)

    fun sampleCount(durationUs: Long, stepUs: Long): Int = (durationUs / stepUs).toInt() + 1

    /** Smoothstep edges (low, high) on the subject probability for these settings. */
    fun edges(c: Cutout): Pair<Float, Float> {
        val mid = 0.5f - c.grow.coerceIn(-1f, 1f) * 0.4f
        val half = 0.02f + c.softness.coerceIn(0f, 1f) * 0.4f
        return (mid - half) to (mid + half)
    }

    /** Opacity 0..1 of a pixel whose subject probability is [p]. */
    fun alpha(p: Float, c: Cutout): Float {
        val (lo, hi) = edges(c)
        val t = ((p - lo) / (hi - lo)).coerceIn(0f, 1f)
        val a = t * t * (3f - 2f * t)
        return if (c.invert) 1f - a else a
    }

    fun alpha8(p: Float, c: Cutout): Int = (alpha(p, c) * 255f).roundToInt()
}
