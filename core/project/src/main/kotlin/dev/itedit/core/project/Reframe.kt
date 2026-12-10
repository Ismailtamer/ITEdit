package dev.itedit.core.project

import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Keyframe
import kotlin.math.abs

/**
 * Auto-reframe (P3-03): follows the subject when a clip goes into a frame of another shape, e.g. 16:9 into 9:16.
 * The phone finds the subject's position in sampled frames; this turns those into a zoom that fills the frame
 * and smooth position keyframes, so the result is plain, editable keyframes on the clip.
 *
 * The clip stays in Fit, scaled up to cover the output; the pan axis is x for wide sources, y for tall ones.
 */
object Reframe {

    /** Subject center at [sourceUs] along the pan axis, 0..1 of the full source frame (left/top = 0); null = none seen. */
    data class Sample(val sourceUs: Long, val center: Float?)

    enum class Smoothing(val label: String, val alpha: Float, val deadZone: Float) {
        STEADY("Steady", 0.15f, 0.08f),
        FOLLOW("Follow", 0.4f, 0.03f),
    }

    /** True when the pan runs horizontally: the (cropped) source is wider than the output. */
    fun pansX(sourceAspect: Float, outputAspect: Float) = sourceAspect > outputAspect

    /** Zoom that makes a Fit source cover an output of [outputAspect]. */
    fun coverScale(sourceAspect: Float, outputAspect: Float): Float =
        if (pansX(sourceAspect, outputAspect)) sourceAspect / outputAspect else outputAspect / sourceAspect

    /**
     * New props for a clip whose full-frame source aspect is [sourceAspect], reframed for [outputAspect]. Crop is
     * honoured: centers are converted into the cropped picture. Returns null when the shapes already match.
     */
    fun plan(props: ClipProps, sourceAspect: Float, outputAspect: Float, samples: List<Sample>, smoothing: Smoothing = Smoothing.STEADY): ClipProps? {
        val c = props.crop
        val aspect = c.aspect(sourceAspect)
        if (abs(aspect - outputAspect) < 0.01f) return null
        val horizontal = pansX(aspect, outputAspect)
        val s = coverScale(aspect, outputAspect)
        val (lo, keep) = if (horizontal) c.left to 1f - c.left - c.right else c.top to 1f - c.top - c.bottom
        val centers = smooth(fill(samples.map { it.center?.let { u -> ((u - lo) / keep).coerceIn(0f, 1f) } }), smoothing)
        val limit = s - 1f
        // Subject at u sits at NDC s(2u - 1); moving by s(1 - 2u) centers it. Clamped so no black edge shows.
        val offsets = centers.map { u -> (s * (1f - 2f * u)).coerceIn(-limit, limit) }
        // Vertically the same formula holds: props.y points down and the top edge is at NDC +s.
        val track = keys(samples.map { it.sourceUs }, offsets)
        val base = props.copy(fit = Fit.FIT, scale = Animated(s))
        return if (horizontal) base.copy(x = track) else base.copy(y = track)
    }

    /** Gaps take the nearest seen value; nothing seen at all means centered. */
    internal fun fill(values: List<Float?>): List<Float> {
        if (values.all { it == null }) return values.map { 0.5f }
        val out = values.toMutableList()
        // Forward hold, then backward hold for leading gaps.
        var last: Float? = null
        for (i in out.indices) { if (out[i] != null) last = out[i] else out[i] = last }
        last = null
        for (i in out.indices.reversed()) { if (out[i] != null) last = out[i] else out[i] = last }
        return out.map { it!! }
    }

    /** Median of 5 against detector jitter, a dead zone so small moves don't pan, then forward-backward easing. */
    internal fun smooth(values: List<Float>, smoothing: Smoothing): List<Float> {
        if (values.size < 2) return values
        val median = values.indices.map { i -> values.subList(maxOf(0, i - 2), minOf(values.size, i + 3)).sorted().let { it[it.size / 2] } }
        val held = median.toMutableList()
        var cam = median.first()
        for (i in held.indices) {
            if (abs(median[i] - cam) > smoothing.deadZone) cam = median[i]
            held[i] = cam
        }
        val a = smoothing.alpha
        val fwd = held.toMutableList()
        for (i in 1 until fwd.size) fwd[i] = fwd[i - 1] + a * (held[i] - fwd[i - 1])
        val back = fwd.toMutableList()
        for (i in back.size - 2 downTo 0) back[i] = back[i + 1] + a * (fwd[i] - back[i + 1])
        return back
    }

    /** Linear keyframes, skipping samples that a straight line between kept neighbours already explains. */
    internal fun keys(times: List<Long>, values: List<Float>, tolerance: Float = 0.01f): Animated {
        if (values.isEmpty()) return Animated.ZERO
        if (values.all { abs(it - values.first()) <= tolerance }) return Animated(values.first())
        val kept = mutableListOf(0)
        var anchor = 0
        for (i in 1 until values.size - 1) {
            // Would a straight line from the anchor to the next sample miss any sample in between?
            val j = i + 1
            val miss = (anchor + 1..i).any { k ->
                val t = (times[k] - times[anchor]).toFloat() / (times[j] - times[anchor]).coerceAtLeast(1)
                abs(values[anchor] + (values[j] - values[anchor]) * t - values[k]) > tolerance
            }
            if (miss) {
                kept += i
                anchor = i
            }
        }
        kept += values.lastIndex
        return Animated(values.first(), kept.distinct().map { Keyframe(times[it], values[it], Easing.LINEAR) })
    }

    /**
     * Fallback subject finder for frames without a face: where the picture changed most between two grey
     * frames ([w] x [h], one byte per pixel), along the pan axis. Null when almost nothing moved.
     */
    fun motionCenter(prev: ByteArray, cur: ByteArray, w: Int, h: Int, horizontal: Boolean, minChange: Float = 0.01f): Float? {
        require(prev.size == w * h && cur.size == w * h)
        val bins = DoubleArray(if (horizontal) w else h)
        var total = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            val d = abs((cur[y * w + x].toInt() and 0xff) - (prev[y * w + x].toInt() and 0xff))
            if (d < 12) continue // sensor noise
            bins[if (horizontal) x else y] += d.toDouble()
            total += d
        }
        if (total < minChange * 255.0 * w * h) return null
        val center = bins.indices.sumOf { it * bins[it] } / total
        return ((center + 0.5) / bins.size).toFloat()
    }
}
