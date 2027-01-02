package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** How the letters build up: drawn along their outlines, like Trim Paths / blueprint typography. */
@Serializable
enum class TextReveal(val label: String) { NONE("None"), TRACE("Stroke trace"), BLUEPRINT("Blueprint"), WRITE("Calligraphy") }

/** Slow camera move over the whole title: starts small and pushes in, or starts big and pulls back. */
@Serializable
enum class TextCamera(val label: String) { NONE("None"), PUSH_IN("Push in"), PULL_OUT("Pull out") }

/**
 * Light effects on the letters. [EMERGE], [SCAN] and [BLOOM] reveal the letters out of light; [SHIMMER], [PULSE]
 * and [EDGE] play on letters that are already there.
 */
@Serializable
enum class TextSparkle(val label: String, val legacy: Boolean = false) {
    NONE("None"), SHIMMER("Shimmer"), PULSE("Glow pulse"), EMERGE("Light emerge"), SCAN("Light scan"), BLOOM("Bloom in"), EDGE("Edge light"),
    /** Removed from the picker; projects that used it still open and draw as a shimmer. */
    GLITTER("Glitter", legacy = true);

    /** Light that reveals the letters (they appear out of it). */
    val reveals: Boolean get() = this == EMERGE || this == SCAN || this == BLOOM

    /** Light drawn over the finished letters. */
    val overlay: Boolean get() = this == SHIMMER || this == GLITTER || this == EDGE
}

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
    /** 0.2..2: how strong the light is (brightness and spread). */
    val sparkleAmount: Float = 1f,
    /** Kinetic typography: words, letters or lines moving in one after another, and looping motion. */
    val kinetic: KineticFx = KineticFx(),
    /** 3D look: tilt, perspective, turning and an extruded body. */
    val depth: Depth3D = Depth3D(),
    /** Big soft ghost copy of the text behind it. */
    val echo: Echo = Echo(),
    /** Calligraphy only: brightness of the light on the pen's path (0 = off), drawn in [traceColor] (else gold). */
    val penGlow: Float = 0f,
) {
    val isOn: Boolean get() = reveal != TextReveal.NONE || camera != TextCamera.NONE || sparkle != TextSparkle.NONE || kinetic.isOn || depth.isOn || echo.isOn

    /** The picker's effect, kinetic and 3D rows are separate: these split and merge the three parts. */
    fun base(): TextFx = copy(kinetic = KineticFx(), depth = Depth3D(), echo = Echo())

    /** [b]'s effects with this one's kinetic and 3D parts. */
    fun withBase(b: TextFx): TextFx = b.copy(kinetic = kinetic, depth = depth, echo = echo)

    fun clearBase(): TextFx = withBase(TextFx())

    fun clearKinetic(): TextFx = copy(kinetic = KineticFx())

    /**
     * Calligraphy (pen along each letter) and the kinetic Write-on (letter by letter) both reveal the text; together the
     * letter clip hides the pen. Keeps the one just chosen: the kinetic part when [keepKinetic], else the pen.
     */
    fun withoutWriteClash(keepKinetic: Boolean): TextFx =
        if (reveal == TextReveal.WRITE && kinetic.kind == KineticKind.WRITE) { if (keepKinetic) copy(reveal = TextReveal.NONE) else clearKinetic() } else this

    fun clearDepth(): TextFx = copy(depth = Depth3D())

    fun clearEcho(): TextFx = copy(echo = Echo())

    /** Whether the picture changes with time (the export redraws every frame). */
    val isAnimated: Boolean get() = isOn

    companion object {
        /** One-tap combinations shown as moving tiles. */
        val PRESETS: List<Pair<String, TextFx>> = listOf(
            "Stroke trace" to TextFx(reveal = TextReveal.TRACE),
            "Calligraphy" to TextFx(reveal = TextReveal.WRITE, traceWidth = 0.16f, camera = TextCamera.PUSH_IN, cameraAmount = 0.35f),
            "Glowing calligraphy" to TextFx(reveal = TextReveal.WRITE, traceWidth = 0.14f, revealSpeed = 0.8f, traceColor = 0xFFFFD166.toInt(), penGlow = 1f, camera = TextCamera.PUSH_IN, cameraAmount = 0.25f),
            "Handwriting" to TextFx(reveal = TextReveal.WRITE, traceWidth = 0.12f, revealSpeed = 1.5f),
            "Blueprint" to TextFx(reveal = TextReveal.BLUEPRINT, traceColor = 0xFF4DD2FF.toInt()),
            "Cinematic" to TextFx(camera = TextCamera.PUSH_IN, cameraAmount = 0.7f, cameraSpeed = 0.6f),
            "Light emerge" to TextFx(sparkle = TextSparkle.EMERGE, sparkleColor = 0xFFFFF3B0.toInt()),
            "Light scan" to TextFx(sparkle = TextSparkle.SCAN, sparkleColor = 0xFF9FE7FF.toInt()),
            "Bloom in" to TextFx(sparkle = TextSparkle.BLOOM, sparkleColor = 0xFFFFFFFF.toInt()),
            "Edge light" to TextFx(sparkle = TextSparkle.EDGE, sparkleColor = 0xFF4DD2FF.toInt()),
            "Shimmer" to TextFx(sparkle = TextSparkle.SHIMMER, sparkleColor = 0xFFFFFFFF.toInt()),
            "Glow pulse" to TextFx(sparkle = TextSparkle.PULSE, sparkleColor = 0xFF00E5FF.toInt()),
            "Trace + light" to TextFx(reveal = TextReveal.TRACE, traceColor = 0xFFFFD54F.toInt(), sparkle = TextSparkle.EMERGE, sparkleColor = 0xFFFFE082.toInt()),
            "Cinematic light" to TextFx(camera = TextCamera.PUSH_IN, cameraAmount = 0.35f, cameraSpeed = 0.8f, sparkle = TextSparkle.BLOOM, sparkleColor = 0xFFFFF3B0.toInt()),
        )
    }
}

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

    /** Calligraphy: how much of the pen's path is written at [p]; done at 85 %. */
    fun writeStrokeProgress(p: Float): Float = (p / 0.85f).coerceIn(0f, 1f)

    /** Glow on the pen's path at [t] = time / reveal duration (not clamped): full while writing, then settles to 35 %. */
    fun penGlowLevel(t: Float): Float = if (t < 0.85f) 1f else 1f - 0.65f * smooth(((t - 0.85f) / 0.45f).coerceIn(0f, 1f))

    /** Brightness of the pen's moving tip: on while writing, gone as the last stroke ends. */
    fun penTipLevel(strokeProgress: Float): Float = if (strokeProgress <= 0f) 0f else 1f - smooth(((strokeProgress - 0.95f) / 0.05f).coerceIn(0f, 1f))

    /** Calligraphy: how much of the not yet written bowls is filled in, only in the last 15 % so strokes read first. */
    fun writeFill(p: Float): Float = smooth(((p - 0.85f) / 0.15f).coerceIn(0f, 1f))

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

    /** How long the light takes to reveal the letters at [fx]'s speed, never more than 80 % of a [clipUs] long title. */
    fun lightDurationUs(fx: TextFx, clipUs: Long): Long {
        val base = when (fx.sparkle) { TextSparkle.EMERGE -> 1_800_000L; TextSparkle.SCAN -> 1_600_000L; else -> 1_400_000L }
        return min((base / fx.sparkleSpeed.coerceIn(0.1f, 6f)).toLong(), (clipUs * 0.8f).toLong()).coerceAtLeast(1)
    }

    /** 0..1 progress of the light reveal; 1 for light that does not reveal. */
    fun lightProgress(fx: TextFx, localUs: Long, clipUs: Long): Float =
        if (!fx.sparkle.reveals) 1f else (localUs.toFloat() / lightDurationUs(fx, clipUs)).coerceIn(0f, 1f)

    /** Where comet [i] sits along its outline (0..1) at [timeSec]; the comets spread out so they chase each other. */
    fun edgePhase(timeSec: Float, speed: Float, i: Int): Float {
        val x = timeSec * speed.coerceIn(0.1f, 6f) * 0.45f + i * 0.137f
        return x - floor(x)
    }

    /** Position 0..1 along the box of the shimmer band at [timeSec]; sweeps in from the left, rests, repeats. */
    fun shimmerPos(timeSec: Float, speed: Float): Float {
        val period = 2.4f / speed.coerceIn(0.1f, 6f)
        val x = (timeSec % period) / period
        return -0.3f + 1.6f * x
    }

    /** Breathing 0..1 for the glow pulse. */
    fun pulse(timeSec: Float, speed: Float): Float = 0.5f + 0.5f * sin(2 * PI * timeSec * speed.coerceIn(0.1f, 6f) * 0.6f).toFloat()

    private fun smooth(x: Float) = x * x * (3f - 2f * x)

}
