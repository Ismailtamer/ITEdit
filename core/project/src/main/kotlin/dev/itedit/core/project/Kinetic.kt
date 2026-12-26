package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** How each unit of a kinetic title moves in. */
@Serializable
enum class KineticKind(val label: String) {
    NONE("None"), RISE("Rise"), DROP("Drop"), SLIDE("Slide"), ZOOM("Zoom"), SPIN("Spin"), FLIP("Flip"), WRITE("Write-on"), TURN("Turn 3D"), TUMBLE("Tumble 3D"), TRACK("Tracking")
}

/** What moves separately: words, single letters (Latin only, Arabic always moves whole words) or lines. */
@Serializable
enum class KineticUnit(val label: String) { WORD("Words"), LETTER("Letters"), LINE("Lines") }

/** The order the units start in. */
@Serializable
enum class KineticOrder(val label: String) { FORWARD("In order"), REVERSE("Reverse"), CENTER("From centre"), EDGES("From edges"), RANDOM("Random") }

/** Where a unit comes from; [AUTO] is the motion's own direction. */
@Serializable
enum class KineticDir(val label: String) { AUTO("Auto"), UP("Above"), DOWN("Below"), LEFT("Left"), RIGHT("Right"), RANDOM("Random") }

@Serializable
enum class KineticEase(val label: String) { OUT("Smooth"), BACK("Overshoot"), ELASTIC("Elastic"), BOUNCE("Bounce"), LINEAR("Linear"), IN_OUT("In-out") }

/** Motion that keeps going after the units have arrived. */
@Serializable
enum class KineticLoop(val label: String) { NONE("None"), WAVE("Wave"), FLOAT("Float"), SHAKE("Shake"), BREATHE("Breathe") }

/**
 * Kinetic typography: words, letters or lines move in one after another (and optionally out again, and keep moving
 * in a loop). Part of [TextFx], so it stacks with styles and the other effects. Speeds are multipliers (1 = as
 * designed); [distance] and [rotation] scale how far a unit travels and turns. All fields default to "off".
 */
@Serializable
data class KineticFx(
    val kind: KineticKind = KineticKind.NONE,
    val unit: KineticUnit = KineticUnit.WORD,
    val order: KineticOrder = KineticOrder.FORWARD,
    val dir: KineticDir = KineticDir.AUTO,
    val ease: KineticEase = KineticEase.BACK,
    val speed: Float = 1f,
    /** Delay between units as a fraction of one unit's time. */
    val stagger: Float = 0.35f,
    /** How far units travel, in text heights. */
    val distance: Float = 1f,
    /** Scale a unit starts from (zoom, spin). */
    val startScale: Float = 0f,
    /** Degrees a unit turns while arriving (spin). */
    val rotation: Float = 90f,
    /** How far an overshoot or back ease goes past its mark. */
    val overshoot: Float = 1f,
    val fade: Boolean = true,
    /** 0..1: random jitter in start times. */
    val randomness: Float = 0f,
    /** Units leave again at the end, in the same order. */
    val outro: Boolean = false,
    /** Captions: units start when their word is spoken instead of by [stagger]. */
    val syncToSpeech: Boolean = false,
    val loop: KineticLoop = KineticLoop.NONE,
    val loopAmount: Float = 0.5f,
    val loopSpeed: Float = 1f,
) {
    val isOn: Boolean get() = kind != KineticKind.NONE || loop != KineticLoop.NONE

    companion object {
        /** One-tap kinetic looks shown as moving tiles. */
        val PRESETS: List<Pair<String, KineticFx>> = listOf(
            "Rise words" to KineticFx(KineticKind.RISE, ease = KineticEase.OUT),
            "Drop letters" to KineticFx(KineticKind.DROP, KineticUnit.LETTER, ease = KineticEase.BOUNCE, stagger = 0.2f),
            "Slide in" to KineticFx(KineticKind.SLIDE, ease = KineticEase.OUT),
            "Pop words" to KineticFx(KineticKind.ZOOM, ease = KineticEase.BACK, stagger = 0.5f),
            "Zoom through" to KineticFx(KineticKind.ZOOM, startScale = 3f, ease = KineticEase.OUT),
            "Spin letters" to KineticFx(KineticKind.SPIN, KineticUnit.LETTER, startScale = 0.2f, rotation = 180f, stagger = 0.2f),
            "Write-on" to KineticFx(KineticKind.WRITE, KineticUnit.LETTER, ease = KineticEase.LINEAR, stagger = 0.5f, distance = 0f),
            "Write-on lift" to KineticFx(KineticKind.WRITE, KineticUnit.LETTER, ease = KineticEase.OUT, stagger = 0.4f, distance = 0.25f, dir = KineticDir.DOWN),
            "Flip" to KineticFx(KineticKind.FLIP, KineticUnit.LETTER, ease = KineticEase.OUT, stagger = 0.25f),
            "Turn 3D" to KineticFx(KineticKind.TURN, KineticUnit.LETTER, rotation = 90f, ease = KineticEase.BACK, stagger = 0.25f),
            "Tumble 3D" to KineticFx(KineticKind.TUMBLE, KineticUnit.LETTER, rotation = 90f, ease = KineticEase.OUT, stagger = 0.25f),
            "Tracking" to KineticFx(KineticKind.TRACK, KineticUnit.LETTER, ease = KineticEase.OUT, stagger = 0f, distance = 1.5f),
            "Elastic" to KineticFx(KineticKind.RISE, KineticUnit.LETTER, ease = KineticEase.ELASTIC, stagger = 0.2f),
            "Random pop" to KineticFx(KineticKind.ZOOM, KineticUnit.LETTER, order = KineticOrder.RANDOM, ease = KineticEase.BACK, stagger = 0.3f),
            "Wave" to KineticFx(loop = KineticLoop.WAVE),
            "Float" to KineticFx(loop = KineticLoop.FLOAT),
            "Shake" to KineticFx(loop = KineticLoop.SHAKE),
            "Rise + wave" to KineticFx(KineticKind.RISE, KineticUnit.LETTER, ease = KineticEase.BACK, loop = KineticLoop.WAVE),
        )
    }
}

/** How one unit looks at one moment: opacity, offsets in text heights, spread from the text's centre, scales and rotation. */
data class UnitFrame(
    val alpha: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    /** Horizontal push away from the text centre, as a multiple of the unit's distance from it. */
    val spread: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotation: Float = 0f,
    /** 3D turn about the horizontal and vertical axes, degrees (turn, tumble). */
    val rotX: Float = 0f,
    val rotY: Float = 0f,
)

/** Pure timing and motion maths of [KineticFx]; the painter only draws. */
object KineticMath {
    private const val UNIT_US = 500_000f

    /** Start position of each of [n] units (index = reading order) under [order]. */
    fun order(order: KineticOrder, n: Int): IntArray {
        val idx = (0 until n).toList()
        val sorted = when (order) {
            KineticOrder.FORWARD -> idx
            KineticOrder.REVERSE -> idx.reversed()
            KineticOrder.CENTER -> idx.sortedWith(compareBy({ abs(it - (n - 1) / 2f) }, { it }))
            KineticOrder.EDGES -> idx.sortedWith(compareBy({ -abs(it - (n - 1) / 2f) }, { it }))
            KineticOrder.RANDOM -> idx.sortedBy { hash(it, 3) }
        }
        val out = IntArray(n)
        sorted.forEachIndexed { position, unit -> out[unit] = position }
        return out
    }

    /**
     * Frame of unit [rank] of [n] at [localUs] into a title [clipUs] long; [position] is its place in the start order
     * (see [order]). [startUs] overrides the start time (captions: when the word is spoken).
     */
    fun frame(k: KineticFx, rank: Int, position: Int, n: Int, localUs: Long, clipUs: Long, startUs: Long? = null): UnitFrame {
        if (n <= 0 || !k.isOn) return UnitFrame()
        val unitUs = (UNIT_US / k.speed.coerceIn(0.1f, 6f)).toLong().coerceAtLeast(40_000)
        var step = (k.stagger.coerceIn(0f, 2f) * unitUs).toLong()
        // Everything must have arrived by 70 % of the clip.
        val maxSpan = (clipUs * 0.7f).toLong()
        if (n > 1 && (n - 1) * step + unitUs > maxSpan) step = ((maxSpan - unitUs).coerceAtLeast(0) / (n - 1))
        val jitter = (k.randomness.coerceIn(0f, 1f) * hash(rank, 7) * unitUs * 0.6f).toLong()
        var p = 1f
        if (k.kind != KineticKind.NONE) {
            val t0 = (startUs ?: (position * step)) + jitter
            p = ((localUs - t0).toFloat() / unitUs).coerceIn(0f, 1f)
            if (k.outro) p = min(p, ((clipUs - localUs - (n - 1 - position) * step).toFloat() / unitUs).coerceIn(0f, 1f))
        }
        val e = ease(k.ease, p, k.overshoot)
        val r = 1f - e
        val dist = k.distance.coerceIn(0f, 4f)
        var dx = 0f
        var dy = 0f
        var spread = 0f
        var sx = 1f
        var sy = 1f
        var rot = 0f
        var rotX = 0f
        var rotY = 0f
        fun travel(auto: KineticDir) {
            val (vx, vy) = dirVec(if (k.dir == KineticDir.AUTO) auto else k.dir, rank)
            dx = vx * r * dist * 0.8f
            dy = vy * r * dist * 0.8f
        }
        when (k.kind) {
            KineticKind.RISE -> travel(KineticDir.DOWN)
            KineticKind.DROP -> travel(KineticDir.UP)
            KineticKind.SLIDE -> travel(KineticDir.LEFT)
            KineticKind.ZOOM -> { val s = k.startScale + (1f - k.startScale) * e; sx = s; sy = s }
            KineticKind.SPIN -> { val s = k.startScale + (1f - k.startScale) * e; sx = s; sy = s; rot = k.rotation * r }
            KineticKind.FLIP -> sy = cos(PI.toFloat() * r)
            KineticKind.WRITE -> if (k.distance > 0f) travel(KineticDir.DOWN)
            KineticKind.TURN -> rotY = k.rotation * r
            KineticKind.TUMBLE -> rotX = k.rotation * r
            KineticKind.TRACK -> spread = r * dist * 1.5f
            KineticKind.NONE -> Unit
        }
        val loopT = localUs / 1e6f * k.loopSpeed.coerceIn(0.1f, 6f)
        val a = k.loopAmount.coerceIn(0f, 2f)
        val w = if (k.kind == KineticKind.NONE) 1f else e
        when (k.loop) {
            KineticLoop.WAVE -> dy += w * a * 0.5f * sin(2 * PI * (loopT * 0.8 + position * 0.12)).toFloat()
            KineticLoop.FLOAT -> {
                dy += w * a * 0.3f * sin(2 * PI * (loopT * 0.4 + position * 0.2)).toFloat()
                rot += w * a * 3f * sin(2 * PI * (loopT * 0.3 + position * 0.17)).toFloat()
            }
            KineticLoop.SHAKE -> {
                val tick = floor(loopT * 18f).toInt()
                dx += w * a * 0.12f * (hash(position + tick * 31, 11) - 0.5f) * 2f
                dy += w * a * 0.12f * (hash(position + tick * 31, 13) - 0.5f) * 2f
            }
            KineticLoop.BREATHE -> { val s = 1f + w * a * 0.12f * sin(2 * PI * (loopT * 0.6 + position * 0.1)).toFloat(); sx *= s; sy *= s }
            KineticLoop.NONE -> Unit
        }
        val alpha = when {
            k.kind == KineticKind.NONE -> 1f
            k.fade -> (p * 2.5f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            else -> if (p > 0f) 1f else 0f
        }
        return UnitFrame(alpha, dx, dy, spread, sx, sy, rot, rotX, rotY)
    }

    /** Unit vector (x right, y down) a unit travels *from*, as the direction it comes from. */
    private fun dirVec(dir: KineticDir, rank: Int): Pair<Float, Float> = when (dir) {
        KineticDir.UP -> 0f to -1f
        KineticDir.DOWN -> 0f to 1f
        KineticDir.LEFT -> -1f to 0f
        KineticDir.RIGHT -> 1f to 0f
        else -> { val a = hash(rank, 5) * 2f * PI.toFloat(); cos(a) to sin(a) }
    }

    fun ease(kind: KineticEase, p: Float, overshoot: Float): Float {
        val x = p.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        return when (kind) {
            KineticEase.LINEAR -> x
            KineticEase.OUT -> 1f - (1f - x) * (1f - x) * (1f - x)
            KineticEase.IN_OUT -> x * x * (3f - 2f * x)
            KineticEase.BACK -> { val c = 1.70158f * overshoot.coerceIn(0f, 3f); val t = x - 1f; 1f + (c + 1f) * t * t * t + c * t * t }
            KineticEase.ELASTIC -> {
                val amp = overshoot.coerceIn(0.2f, 3f)
                (Math.pow(2.0, -10.0 * x) * sin((x * 10.0 - 0.75) * (2.0 * PI / 3.0)) * amp).toFloat() + 1f
            }
            KineticEase.BOUNCE -> {
                val n = 7.5625f
                when {
                    x < 1f / 2.75f -> n * x * x
                    x < 2f / 2.75f -> { val t = x - 1.5f / 2.75f; n * t * t + 0.75f }
                    x < 2.5f / 2.75f -> { val t = x - 2.25f / 2.75f; n * t * t + 0.9375f }
                    else -> { val t = x - 2.625f / 2.75f; n * t * t + 0.984375f }
                }
            }
        }
    }

    private fun hash(i: Int, salt: Int): Float {
        val v = sin((i * 12.9898f + salt * 78.233f).toDouble()) * 43758.5453
        return (v - floor(v)).toFloat()
    }
}
