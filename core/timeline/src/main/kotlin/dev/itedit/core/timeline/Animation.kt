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
    HOLD(0f, 0f, 1f, 1f),
    /** Goes past the target and settles back (P2-13). */
    OVERSHOOT(0.34f, 1.56f, 0.64f, 1f),
    /** Pulls back first, then moves. */
    ANTICIPATE(0.36f, -0.56f, 0.66f, 1f),
    /** Slow start and end, fast middle. */
    SNAP(0.9f, 0f, 0.1f, 1f);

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

/** A custom easing curve from the graph editor (P2-13): handles (x1, y1) and (x2, y2); x stays in 0..1. */
@Serializable
data class Bezier(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    init {
        require(x1 in 0f..1f && x2 in 0f..1f) { "Bezier handle x must be in 0..1" }
    }

    fun apply(t: Float): Float = if (t <= 0f) 0f else if (t >= 1f) 1f else CubicBezier.y(x1, y1, x2, y2, t)

    companion object {
        fun of(e: Easing) = Bezier(e.x1, e.y1, e.x2, e.y2)
    }
}

/**
 * A value at a point in the clip's *source* time; [easing] shapes the segment that starts here, unless a custom
 * [curve] is set.
 */
@Serializable
data class Keyframe(val sourceUs: Long, val value: Float, val easing: Easing = Easing.EASE_IN_OUT, val curve: Bezier? = null) {
    fun ease(t: Float): Float = if (curve != null && easing != Easing.HOLD) curve.apply(t) else easing.apply(t)
}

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
        return a.value + (b.value - a.value) * a.ease(t)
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
        copy(keys = keys.map { if (abs(it.sourceUs - sourceUs) <= toleranceUs) it.copy(easing = easing, curve = null) else it })

    /** Sets a custom curve on the keyframe at [sourceUs] (null goes back to its preset easing). */
    fun setCurve(sourceUs: Long, curve: Bezier?, toleranceUs: Long): Animated =
        copy(keys = keys.map { if (abs(it.sourceUs - sourceUs) <= toleranceUs) it.copy(curve = curve) else it })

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
    /**
     * Keyframes for color and mask settings (P2-13). Only animated ones are stored; their static value lives in
     * the clip's [ColorAdjust] / [Mask]. Read and write through [Clip.animated] / [Clip.withAnimated].
     */
    val more: Map<Prop, Animated> = emptyMap(),
) {
    /** Transform props only; use [Clip.animated] for every prop. */
    fun get(prop: Prop): Animated = when (prop) {
        Prop.X -> x
        Prop.Y -> y
        Prop.SCALE -> scale
        Prop.ROTATION -> rotation
        Prop.OPACITY -> opacity
        Prop.VOLUME -> volume
        else -> error("$prop is not a transform prop")
    }

    fun with(prop: Prop, a: Animated): ClipProps = when (prop) {
        Prop.X -> copy(x = a)
        Prop.Y -> copy(y = a)
        Prop.SCALE -> copy(scale = a)
        Prop.ROTATION -> copy(rotation = a)
        Prop.OPACITY -> copy(opacity = a)
        Prop.VOLUME -> copy(volume = a)
        else -> error("$prop is not a transform prop")
    }

    /** True when any color prop has keyframes. */
    val colorAnimated: Boolean get() = more.keys.any { it.group == PropGroup.COLOR }
    val maskAnimated: Boolean get() = more.keys.any { it.group == PropGroup.MASK }

    /** [base] with keyframed color props evaluated at [sourceUs]. */
    fun colorAt(base: ColorAdjust, sourceUs: Long): ColorAdjust =
        more.entries.fold(base) { c, (p, a) -> p.color?.let { c.with(it, a.at(sourceUs)) } ?: c }

    /** [base] with keyframed mask props evaluated at [sourceUs], clamped to valid ranges. */
    fun maskAt(base: Mask, sourceUs: Long): Mask =
        more.entries.fold(base) { m, (p, a) -> if (p.group == PropGroup.MASK) p.setMask(m, a.at(sourceUs)) else m }

    /** True when nothing differs from the defaults (render can skip effects). */
    val isIdentity: Boolean get() = this == ClipProps()

    /** Every keyframe time used by any property, for drawing ticks on the clip. */
    val keyframeTimes: Set<Long>
        get() = (PropGroup.TRANSFORM.props.map { get(it) } + more.values).flatMapTo(sortedSetOf()) { a -> a.keys.map { it.sourceUs } }
}

enum class PropGroup {
    TRANSFORM, COLOR, MASK;

    val props: List<Prop> get() = Prop.entries.filter { it.group == this }
}

/** Every keyframable clip setting (P2-02, P2-13) with its range. */
@Serializable
enum class Prop(val min: Float, val max: Float, val group: PropGroup = PropGroup.TRANSFORM, val color: ColorControl? = null) {
    X(-2f, 2f), Y(-2f, 2f), SCALE(0.1f, 5f), ROTATION(-360f, 360f), OPACITY(0f, 1f), VOLUME(0f, 2f),
    BRIGHTNESS(-1f, 1f, PropGroup.COLOR, ColorControl.BRIGHTNESS),
    CONTRAST(-1f, 1f, PropGroup.COLOR, ColorControl.CONTRAST),
    SATURATION(-1f, 1f, PropGroup.COLOR, ColorControl.SATURATION),
    TEMPERATURE(-1f, 1f, PropGroup.COLOR, ColorControl.TEMPERATURE),
    MASK_X(0f, 1f, PropGroup.MASK),
    MASK_Y(0f, 1f, PropGroup.MASK),
    MASK_WIDTH(0.05f, 3f, PropGroup.MASK),
    MASK_HEIGHT(0.05f, 2f, PropGroup.MASK),
    MASK_ROTATION(-180f, 180f, PropGroup.MASK),
    MASK_FEATHER(0f, 1f, PropGroup.MASK);

    fun maskValue(m: Mask): Float = when (this) {
        MASK_X -> m.centerX
        MASK_Y -> m.centerY
        MASK_WIDTH -> m.width
        MASK_HEIGHT -> m.height
        MASK_ROTATION -> m.rotation
        MASK_FEATHER -> m.feather
        else -> error("$this is not a mask prop")
    }

    fun setMask(m: Mask, v: Float): Mask {
        val x = v.coerceIn(min, max)
        return when (this) {
            MASK_X -> m.copy(centerX = x)
            MASK_Y -> m.copy(centerY = x)
            MASK_WIDTH -> m.copy(width = x)
            MASK_HEIGHT -> m.copy(height = x)
            MASK_ROTATION -> m.copy(rotation = x)
            MASK_FEATHER -> m.copy(feather = x)
            else -> error("$this is not a mask prop")
        }
    }
}

/** Any prop as an [Animated]: transform props from [ClipProps], color and mask from their keyframes or static value. */
fun Clip.animated(p: Prop): Animated = when (p.group) {
    PropGroup.TRANSFORM -> props.get(p)
    PropGroup.COLOR -> props.more[p] ?: Animated(color.get(p.color!!))
    PropGroup.MASK -> props.more[p] ?: Animated(p.maskValue(mask ?: Mask()))
}

/** Writes [a] back; a color or mask prop without keyframes goes back to the static model. */
fun Clip.withAnimated(p: Prop, a: Animated): Clip = when (p.group) {
    PropGroup.TRANSFORM -> copy(props = props.with(p, a))
    else -> {
        val more = if (a.isAnimated) props.more + (p to a) else props.more - p
        val base = copy(props = props.copy(more = more))
        when {
            a.isAnimated -> base
            p.group == PropGroup.COLOR -> base.copy(color = color.with(p.color!!, a.value))
            else -> base.copy(mask = p.setMask(mask ?: Mask(), a.value))
        }
    }
}
