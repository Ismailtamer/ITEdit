package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How the letters build up: drawn along their outlines, like Trim Paths / blueprint typography. */
@Serializable
enum class TextReveal(val label: String) { NONE("None"), TRACE("Stroke trace"), BLUEPRINT("Blueprint") }

/** Slow camera move over the whole title: starts small and pushes in, or starts big and pulls back. */
@Serializable
enum class TextCamera(val label: String) { NONE("None"), PUSH_IN("Push in"), PULL_OUT("Pull out") }

/** Light on the letters: glitter, a sweeping shine, or a breathing glow. */
@Serializable
enum class TextSparkle(val label: String) { NONE("None"), GLITTER("Glitter"), SHIMMER("Shimmer"), PULSE("Glow pulse") }

/**
 * The special effects tab of a text title. Each group is independent so they stack (trace the letters while the
 * camera pushes in, then glitter). All fields have the "off" defaults, so old projects are unchanged. Speeds are
 * multipliers: 1 = as designed, 2 = twice as fast.
 */
@Serializable
data class TextFx(
    val reveal: TextReveal = TextReveal.NONE,
    val revealSpeed: Float = 1f,
    /** Trace line thickness as a fraction of the text height. */
    val traceWidth: Float = 0.05f,
    /** Trace line color; null = the text color. */
    val traceColor: Int? = null,
    val camera: TextCamera = TextCamera.NONE,
    /** 0..1: how far from the final size the camera starts. */
    val cameraAmount: Float = 0.6f,
    val cameraSpeed: Float = 1f,
    val sparkle: TextSparkle = TextSparkle.NONE,
    val sparkleColor: Int = 0xFFFFF3B0.toInt(),
    val sparkleSpeed: Float = 1f,
    /** 0..2: how many sparkles / how strong the shine or glow. */
    val sparkleAmount: Float = 1f,
) {
    val isOn: Boolean get() = reveal != TextReveal.NONE || camera != TextCamera.NONE || sparkle != TextSparkle.NONE

    /** Whether the picture changes with time (the export redraws every frame). */
    val isAnimated: Boolean get() = isOn

    companion object {
        /** One-tap combinations shown as moving tiles. */
        val PRESETS: List<Pair<String, TextFx>> = listOf(
            "Stroke trace" to TextFx(reveal = TextReveal.TRACE),
            "Blueprint" to TextFx(reveal = TextReveal.BLUEPRINT, traceColor = 0xFF4DD2FF.toInt()),
            "Cinematic" to TextFx(camera = TextCamera.PUSH_IN, cameraAmount = 0.7f, cameraSpeed = 0.6f),
            "Trace + push" to TextFx(reveal = TextReveal.TRACE, camera = TextCamera.PUSH_IN, cameraAmount = 0.35f, cameraSpeed = 0.8f),
            "Glitter" to TextFx(sparkle = TextSparkle.GLITTER),
            "Shimmer" to TextFx(sparkle = TextSparkle.SHIMMER, sparkleColor = 0xFFFFFFFF.toInt()),
            "Glow pulse" to TextFx(sparkle = TextSparkle.PULSE, sparkleColor = 0xFF00E5FF.toInt()),
            "Gold reveal" to TextFx(reveal = TextReveal.TRACE, traceColor = 0xFFFFD54F.toInt(), sparkle = TextSparkle.GLITTER, sparkleColor = 0xFFFFE082.toInt()),
        )
    }
}

/** One glitter star: where it sits on the text box (0..1), its twinkle phase and relative size. */
data class Spark(val u: Float, val v: Float, val phase: Float, val size: Float)

/** Pure timing and layout maths of [TextFx]; the renderer only draws. */
object TextFxMath {
    private const val REVEAL_BASE_US = 1_400_000L

    /** How long the outline takes to draw at [speed] (1 = 1.4 s), never more than 80 % of a [clipUs] long title. */
    fun revealDurationUs(speed: Float, clipUs: Long): Long =
        min((REVEAL_BASE_US / speed.coerceIn(0.2f, 6f)).toLong(), (clipUs * 0.8f).toLong()).coerceAtLeast(1)

    /** 0..1 progress of the whole reveal [localUs] into the title. */
    fun revealProgress(fx: TextFx, localUs: Long, clipUs: Long): Float =
        if (fx.reveal == TextReveal.NONE) 1f else (localUs.toFloat() / revealDurationUs(fx.revealSpeed, clipUs)).coerceIn(0f, 1f)

    /**
     * Progress of outline piece [i] of [n] when the whole reveal is at [p]. Pieces start one after another
     * (reading order) but overlap, so letters build as a wave.
     */
    fun pieceProgress(p: Float, i: Int, n: Int): Float {
        if (p >= 1f) return 1f
        if (n <= 1) return p.coerceIn(0f, 1f)
        val k = 0.5f
        val span = 1f / (1f + (n - 1) * k)
        return ((p - i * k * span) / span).coerceIn(0f, 1f)
    }

    /** Opacity of the solid letters: they fade in over the last 30 % of the reveal. */
    fun fillAlpha(p: Float): Float = smooth(((p - 0.7f) / 0.3f).coerceIn(0f, 1f))

    /** Extra scale from the camera move at [localUs]; settles at exactly 1 so the layout lands where it was set. */
    fun cameraScale(fx: TextFx, localUs: Long, clipUs: Long): Float {
        if (fx.camera == TextCamera.NONE || clipUs <= 0) return 1f
        val t = smooth((localUs * fx.cameraSpeed.coerceIn(0.1f, 6f) / clipUs).coerceIn(0f, 1f))
        val a = fx.cameraAmount.coerceIn(0f, 1f)
        val start = if (fx.camera == TextCamera.PUSH_IN) 1f - 0.85f * a else 1f + 1.5f * a
        return start + (1f - start) * t
    }

    /** Twinkle strength 0..1 of a sparkle with [phase] at [timeSec]; mostly dark, with short bright flashes. */
    fun twinkle(phase: Float, timeSec: Float, speed: Float): Float {
        val s = sin(2 * PI * (timeSec * speed.coerceIn(0.1f, 6f) * 0.8f + phase)).toFloat()
        val v = max(0f, s)
        return v * v * v
    }

    /** [count] deterministic sparkles (same every frame and export). */
    fun sparks(count: Int): List<Spark> = List(count.coerceAtLeast(0)) { i ->
        Spark(hash(i, 1), hash(i, 2), hash(i, 3), 0.5f + hash(i, 4))
    }

    /** Number of glitter stars for [amount] (0..2). */
    fun sparkCount(amount: Float): Int = (14 * amount.coerceIn(0f, 2f)).toInt()

    /** Position 0..1 along the box of the shimmer band at [timeSec]; sweeps in from the left, rests, repeats. */
    fun shimmerPos(timeSec: Float, speed: Float): Float {
        val period = 2.4f / speed.coerceIn(0.1f, 6f)
        val x = (timeSec % period) / period
        return -0.3f + 1.6f * x
    }

    /** Breathing 0..1 for the glow pulse. */
    fun pulse(timeSec: Float, speed: Float): Float = 0.5f + 0.5f * sin(2 * PI * timeSec * speed.coerceIn(0.1f, 6f) * 0.6f).toFloat()

    private fun smooth(x: Float) = x * x * (3f - 2f * x)

    private fun hash(i: Int, salt: Int): Float {
        val v = sin((i * 12.9898f + salt * 78.233f).toDouble()) * 43758.5453
        return (v - floor(v)).toFloat()
    }
}
