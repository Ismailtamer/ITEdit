package dev.itedit.core.timeline

import kotlinx.serialization.Serializable
import kotlin.math.floor

/**
 * Speed ramp shapes as speed multipliers over the ramp's progress 0..1 (piecewise linear between points).
 * Names follow common editor presets; the curves are our own.
 */
@Serializable
enum class SpeedRamp(val label: String, private val points: List<Pair<Float, Float>>) {
    NONE("None", listOf(0f to 1f, 1f to 1f)),
    MONTAGE("Montage", listOf(0f to 2.5f, 0.35f to 2.5f, 0.5f to 0.5f, 0.65f to 2.5f, 1f to 2.5f)),
    HERO("Hero", listOf(0f to 1f, 0.3f to 1f, 0.45f to 0.3f, 0.6f to 0.3f, 0.75f to 1f, 1f to 1f)),
    BULLET("Bullet", listOf(0f to 2f, 0.4f to 2f, 0.5f to 0.2f, 0.6f to 2f, 1f to 2f)),
    FLASH_IN("Flash in", listOf(0f to 4f, 0.5f to 1f, 1f to 1f)),
    FLASH_OUT("Flash out", listOf(0f to 1f, 0.5f to 1f, 1f to 4f)),
    JUMP("Jump cut", listOf(0f to 1f, 0.42f to 1f, 0.5f to 5f, 0.58f to 1f, 1f to 1f));

    fun multiplier(r: Float): Float {
        val x = r.coerceIn(0f, 1f)
        val i = points.indexOfLast { it.first <= x }.coerceAtMost(points.size - 2)
        val (x0, y0) = points[i]
        val (x1, y1) = points[i + 1]
        return if (x1 == x0) y1 else y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }
}

/**
 * Clip speed: a constant [factor] times an optional [ramp].
 *
 * The ramp is anchored in absolute source time ([rampStartUs]..[rampEndUs]), so split and trim keep its shape
 * without rewriting it. Inside the window speed is piecewise constant over [STEPS] equal steps (value at each
 * step's middle); outside it the end speeds continue. Media3's SpeedProvider plays exactly these steps.
 *
 * Timeline length of a source range is `timeOf(end) - timeOf(start)`, where [timeOf] is a rounded integral of
 * 1/speed over absolute source time. That makes lengths exactly additive: splitting never moves later clips.
 */
@Serializable
data class Speed(
    val factor: Float = 1f,
    val ramp: SpeedRamp = SpeedRamp.NONE,
    val rampStartUs: Long = 0,
    val rampEndUs: Long = 0,
    /** Keep voice pitch when sped up or slowed down. */
    val keepPitch: Boolean = true,
) {
    init {
        require(factor in MIN..MAX) { "Speed $factor out of range" }
    }

    val isNormal: Boolean get() = factor == 1f && !isRamped

    /** True once a ramp is set and anchored to a source window. */
    val isRamped: Boolean get() = ramp != SpeedRamp.NONE && rampEndUs > rampStartUs

    /** Speed of ramp step [k] (clamped to 0 until STEPS). */
    fun step(k: Int): Float =
        if (!isRamped) factor else factor * ramp.multiplier((k.coerceIn(0, STEPS - 1) + 0.5f) / STEPS)

    private val stepUs: Double get() = (rampEndUs - rampStartUs).toDouble() / STEPS

    /** Speed at absolute source time [sourceUs]. */
    fun speedAt(sourceUs: Long): Float =
        if (!isRamped) factor else step(floor((sourceUs - rampStartUs) / stepUs).toInt())

    /** Next absolute source time after [sourceUs] where the speed changes, or null. */
    fun nextChangeUs(sourceUs: Long): Long? {
        if (!isRamped || sourceUs >= rampEndUs) return null
        if (sourceUs < rampStartUs) return rampStartUs
        val k = floor((sourceUs - rampStartUs) / stepUs).toInt() + 1
        return if (k >= STEPS) null else (rampStartUs + k * stepUs).toLong().coerceAtLeast(sourceUs + 1)
    }

    /** Unrounded integral of 1/speed from the ramp start to absolute source time [sourceUs]. */
    fun integral(sourceUs: Long): Double {
        if (!isRamped) return sourceUs / factor.toDouble()
        val x = (sourceUs - rampStartUs).toDouble()
        if (x <= 0) return x / step(0)
        val w = stepUs
        var t = 0.0
        var k = 0
        var left = x
        while (k < STEPS && left > w) {
            t += w / step(k)
            left -= w
            k++
        }
        return t + left / step(k)
    }

    /** Inverse of [integral]: absolute source time at integral value [t]. */
    fun inverse(t: Double): Double {
        if (!isRamped) return t * factor
        if (t <= 0) return rampStartUs + t * step(0)
        val w = stepUs
        var s = rampStartUs.toDouble()
        var left = t
        var k = 0
        while (k < STEPS && left > w / step(k)) {
            left -= w / step(k)
            s += w
            k++
        }
        return s + left * step(k)
    }

    /** Rounded timeline position of absolute source time [sourceUs]; differences give lengths. */
    fun timeOf(sourceUs: Long): Long = Math.round(integral(sourceUs))

    /** Source time shown [elapsedUs] of timeline time after source time [fromSourceUs] (may extrapolate). */
    fun sourceAfter(fromSourceUs: Long, elapsedUs: Long): Long =
        if (isNormal) fromSourceUs + elapsedUs else Math.round(inverse(timeOf(fromSourceUs).toDouble() + elapsedUs))

    /** Anchor an unanchored ramp to the source range [sourceStartUs, sourceEndUs). */
    fun anchoredTo(sourceStartUs: Long, sourceEndUs: Long): Speed =
        if (ramp != SpeedRamp.NONE && rampEndUs <= rampStartUs) copy(rampStartUs = sourceStartUs, rampEndUs = sourceEndUs)
        else this

    companion object {
        const val STEPS = 64
        const val MIN = 0.1f
        const val MAX = 100f
        val PRESETS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 10f, 100f)
    }
}
