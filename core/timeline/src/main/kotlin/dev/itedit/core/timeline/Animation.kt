package dev.itedit.core.timeline

import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * Easing between two keyframes as a CSS-style cubic Bezier (0,0)-(x1,y1)-(x2,y2)-(1,1).
 * [HOLD] keeps the left value until the next keyframe.
 */
@Serializable
enum class Easing(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    LINEAR(0f, 0f, 1f, 1f),
    EASE_IN(0.42f, 0f, 1f, 1f),
    EASE_OUT(0f, 0f, 0.58f, 1f),
    EASE_IN_OUT(0.42f, 0f, 0.58f, 1f),
    HOLD(0f, 0f, 1f, 1f);

    /** Progress 0..1 at linear time fraction [t] 0..1. */
    fun apply(t: Float): Float {
        if (this == HOLD) return 0f
        if (this == LINEAR || t <= 0f || t >= 1f) return t.coerceIn(0f, 1f)
        return CubicBezier.y(x1, y1, x2, y2, t)
    }
}

internal object CubicBezier {
    private fun coord(p1: Float, p2: Float, s: Float): Float {
        val u = 1 - s
        return 3 * u * u * s * p1 + 3 * u * s * s * p2 + s * s * s
    }

    private fun slope(p1: Float, p2: Float, s: Float): Float {
        val u = 1 - s
        return 3 * u * u * p1 + 6 * u * s * (p2 - p1) + 3 * s * s * (1 - p2)
    }

    /** Solves x(s) = [x] for s (Newton, then bisection fallback) and returns y(s). */
    fun y(x1: Float, y1: Float, x2: Float, y2: Float, x: Float): Float {
        var s = x
        repeat(8) {
            val err = coord(x1, x2, s) - x
            if (abs(err) < 1e-5f) return coord(y1, y2, s)
            val d = slope(x1, x2, s)
            if (abs(d) < 1e-6f) return@repeat
            s -= err / d
        }
        var lo = 0f
        var hi = 1f
        s = x
        repeat(30) {
            val cx = coord(x1, x2, s)
            if (abs(cx - x) < 1e-5f) return coord(y1, y2, s)
            if (cx < x) lo = s else hi = s
            s = (lo + hi) / 2
        }
        return coord(y1, y2, s)
    }
}

/** A value at a point in the clip's *source* time; [easing] shapes the segment that starts here. */
@Serializable
data class Keyframe(val sourceUs: Long, val value: Float, val easing: Easing = Easing.EASE_IN_OUT)

/** A property that is [value] when it has no keyframes, else interpolated between them. */
@Serializable
data class Animated(val value: Float, val keys: List<Keyframe> = emptyList()) {

    val isAnimated: Boolean get() = keys.isNotEmpty()

    fun at(sourceUs: Long): Float {
        if (keys.isEmpty()) return value
        val first = keys.first()
        if (sourceUs <= first.sourceUs) return first.value
        val last = keys.last()
        if (sourceUs >= last.sourceUs) return last.value
        val i = keys.indexOfLast { it.sourceUs <= sourceUs }
        val a = keys[i]
        val b = keys[i + 1]
        val t = (sourceUs - a.sourceUs).toFloat() / (b.sourceUs - a.sourceUs)
        return a.value + (b.value - a.value) * a.easing.apply(t)
    }

    /** Sets the value at [sourceUs]: updates a keyframe there, adds one if animated, else changes the base. */
    fun set(sourceUs: Long, v: Float, toleranceUs: Long): Animated {
        if (keys.isEmpty()) return copy(value = v)
        val near = keys.indexOfFirst { abs(it.sourceUs - sourceUs) <= toleranceUs }
        val next = if (near >= 0) {
            keys.toMutableList().also { it[near] = it[near].copy(value = v) }
        } else {
            (keys + Keyframe(sourceUs, v)).sortedBy { it.sourceUs }
        }
        return copy(keys = next)
    }

    /** Adds a keyframe holding the current value at [sourceUs], or removes the one there. */
    fun toggleKeyframe(sourceUs: Long, toleranceUs: Long): Animated {
        val near = keys.indexOfFirst { abs(it.sourceUs - sourceUs) <= toleranceUs }
        return if (near >= 0) {
            val rest = keys.filterIndexed { i, _ -> i != near }
            // Removing the last keyframe keeps its value as the static value.
            if (rest.isEmpty()) Animated(keys[near].value) else copy(keys = rest)
        } else {
            copy(keys = (keys + Keyframe(sourceUs, at(sourceUs))).sortedBy { it.sourceUs })
        }
    }

    fun setEasing(sourceUs: Long, easing: Easing, toleranceUs: Long): Animated =
        copy(keys = keys.map { if (abs(it.sourceUs - sourceUs) <= toleranceUs) it.copy(easing = easing) else it })

    companion object {
        val ONE = Animated(1f)
        val ZERO = Animated(0f)
    }
}

/** How a source with another aspect ratio fills the frame. */
@Serializable
enum class Fit { FIT, FILL }

/** Animatable clip properties. Position is in frame units (-1..1 = edge to edge), rotation in degrees. */
@Serializable
data class ClipProps(
    val x: Animated = Animated.ZERO,
    val y: Animated = Animated.ZERO,
    val scale: Animated = Animated.ONE,
    val rotation: Animated = Animated.ZERO,
    val opacity: Animated = Animated.ONE,
    val volume: Animated = Animated.ONE,
    val fit: Fit = Fit.FIT,
    /** Static crop (P2-05). */
    val crop: Crop = Crop(),
) {
    fun get(prop: Prop): Animated = when (prop) {
        Prop.X -> x
        Prop.Y -> y
        Prop.SCALE -> scale
        Prop.ROTATION -> rotation
        Prop.OPACITY -> opacity
        Prop.VOLUME -> volume
    }

    fun with(prop: Prop, a: Animated): ClipProps = when (prop) {
        Prop.X -> copy(x = a)
        Prop.Y -> copy(y = a)
        Prop.SCALE -> copy(scale = a)
        Prop.ROTATION -> copy(rotation = a)
        Prop.OPACITY -> copy(opacity = a)
        Prop.VOLUME -> copy(volume = a)
    }

    /** True when nothing differs from the defaults (render can skip effects). */
    val isIdentity: Boolean get() = this == ClipProps()

    /** Every keyframe time used by any property, for drawing ticks on the clip. */
    val keyframeTimes: Set<Long> get() = Prop.entries.flatMapTo(sortedSetOf()) { p -> get(p).keys.map { it.sourceUs } }
}

@Serializable
enum class Prop(val min: Float, val max: Float) {
    X(-2f, 2f), Y(-2f, 2f), SCALE(0.1f, 5f), ROTATION(-360f, 360f), OPACITY(0f, 1f), VOLUME(0f, 2f)
}
