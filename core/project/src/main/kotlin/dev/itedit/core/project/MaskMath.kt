package dev.itedit.core.project

import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.MaskShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mask coverage (P2-12), mirrored line by line by the GLSL in `core:media` `MaskEffect` so it can be tested here.
 * Signed distances are in frame heights, negative inside.
 */
object MaskMath {
    /** Coverage 0..1 at frame point [u], [v] (0..1, y down) for a frame of [aspect] = width / height. */
    fun coverage(m: Mask, u: Float, v: Float, aspect: Float): Float {
        val d = distance(m, u, v, aspect) - m.expand
        val f = m.feather * 0.5f + 1e-4f
        val x = ((d + f / 2) / f).coerceIn(0f, 1f)
        val a = 1f - x * x * (3 - 2 * x)
        return if (m.invert) 1f - a else a
    }

    /**
     * Combines [current] coverage with a further mask's coverage [m] (N-30). Mirrors the `uOp` branch in
     * `MaskEffect`, where coverage rides in the frame's alpha from one mask pass to the next.
     */
    fun combine(current: Float, m: Float, op: dev.itedit.core.timeline.MaskOp): Float = when (op) {
        dev.itedit.core.timeline.MaskOp.ADD -> max(current, m)
        dev.itedit.core.timeline.MaskOp.SUBTRACT -> current * (1f - m)
        dev.itedit.core.timeline.MaskOp.INTERSECT -> current * m
    }

    /** Coverage of the first mask combined with every extra one, in order. */
    fun coverage(first: Mask, extra: List<Mask>, u: Float, v: Float, aspect: Float): Float =
        extra.fold(coverage(first, u, v, aspect)) { a, m -> combine(a, coverage(m, u, v, aspect), m.op) }

    fun distance(m: Mask, u: Float, v: Float, aspect: Float): Float {
        val px = (u - m.centerX) * aspect
        val py = v - m.centerY
        val r = -m.rotation * PI.toFloat() / 180f
        val x = px * cos(r) - py * sin(r)
        val y = px * sin(r) + py * cos(r)
        val hw = m.width / 2
        val hh = m.height / 2
        return when (m.shape) {
            MaskShape.LINEAR -> y
            MaskShape.MIRROR -> abs(y) - hh
            MaskShape.CIRCLE -> (hypot(x / hw, y / hh) - 1f) * min(hw, hh)
            MaskShape.RECT -> {
                val rad = m.roundness * min(hw, hh)
                val qx = abs(x) - hw + rad
                val qy = abs(y) - hh + rad
                hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - rad
            }
            MaskShape.HEART -> heart(x / m.height, -y / m.height + 0.5f) * m.height
            MaskShape.STAR -> star(x, -y, hh, 0.5f)
        }
    }

    private fun dot2(x: Float, y: Float) = x * x + y * y

    /** Inigo Quilez's heart SDF (y up, base at 0, top near 1). */
    private fun heart(x0: Float, y: Float): Float {
        val x = abs(x0)
        if (y + x > 1f) return sqrt(dot2(x - 0.25f, y - 0.75f)) - sqrt(2f) / 4f
        val s = max(x + y, 0f) * 0.5f
        return sqrt(min(dot2(x, y - 1f), dot2(x - s, y - s))) * sign(x - y)
    }

    /** Inigo Quilez's 5-point star SDF (y up), outer radius [r], inner ratio [rf]. */
    private fun star(x0: Float, y0: Float, r: Float, rf: Float): Float {
        val k1x = 0.809016994375f
        val k1y = -0.587785252292f
        val k2x = -k1x
        var x = abs(x0)
        var y = y0
        var d = 2f * max(k1x * x + k1y * y, 0f)
        x -= d * k1x; y -= d * k1y
        d = 2f * max(k2x * x + k1y * y, 0f)
        x -= d * k2x; y -= d * k1y
        x = abs(x)
        y -= r
        val bax = rf * -k1y
        val bay = rf * k1x - 1f
        val h = ((x * bax + y * bay) / (bax * bax + bay * bay)).coerceIn(0f, r)
        return hypot(x - bax * h, y - bay * h) * sign(y * bax - x * bay)
    }
}
