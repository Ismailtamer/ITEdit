package dev.itedit.core.project

import dev.itedit.core.timeline.Focus

/** Maths of cinematic focus; the shader in `FocusEffect` repeats [blur] and [depthAt]. */
object FocusMath {
    /** Depth samples: about 2 per second, never more than [maxSamples] in a clip. */
    fun stepUs(durationUs: Long, maxSamples: Int = 150): Long = maxOf(500_000L, durationUs / maxSamples)

    fun sampleCount(durationUs: Long, stepUs: Long): Int = (durationUs / stepUs).toInt() + 1

    /** Focus nearness at [sourceUs]: eased between the pull keys, held before the first and after the last. */
    fun depthAt(focus: Focus, sourceUs: Long): Float {
        val k = focus.keys.sortedBy { it.sourceUs }
        if (k.isEmpty()) return focus.depth
        if (sourceUs <= k.first().sourceUs) return k.first().depth
        if (sourceUs >= k.last().sourceUs) return k.last().depth
        val i = k.indexOfLast { it.sourceUs <= sourceUs }
        val a = k[i]
        val b = k[i + 1]
        val t = (sourceUs - a.sourceUs).toFloat() / (b.sourceUs - a.sourceUs)
        return a.depth + (b.depth - a.depth) * (t * t * (3f - 2f * t))
    }

    /** Blur size 0..1 for a pixel of nearness [near] when the focus sits at [focusAt]. */
    fun blur(near: Float, focusAt: Float, range: Float, strength: Float): Float {
        val d = maxOf(0f, kotlin.math.abs(near - focusAt) - range) / 0.5f
        return (d.coerceIn(0f, 1f) * strength.coerceIn(0f, 1f))
    }

    /** Adds or replaces the pull key within 0.2 s of [sourceUs]. */
    fun withKey(focus: Focus, sourceUs: Long, depth: Float): Focus {
        val kept = focus.keys.filter { kotlin.math.abs(it.sourceUs - sourceUs) > 200_000L }
        return focus.copy(keys = (kept + dev.itedit.core.timeline.FocusKey(sourceUs, depth.coerceIn(0f, 1f))).sortedBy { it.sourceUs })
    }
}
