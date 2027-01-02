package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How particles move. */
@Serializable
enum class ParticleKind(val label: String) {
    /** Slow upward drift with a gentle sway (gold dust, fireflies). */
    FLOAT("Float up"),
    /** Falling with sway (snow, petals). */
    FALL("Fall"),
    /** Rising fast and shrinking (embers, sparks). */
    RISE("Rise"),
}

/**
 * A full-frame field of soft glowing dots (gold dust, snow, embers, fireflies) drawn by a title layer, so it sits on
 * the timeline like any layer: move, trim, fade in and out, change its colour. [sizeFraction] is the dot radius as a
 * fraction of the frame height, [speed] a multiplier (1 = about one frame height in 20 s), [twinkle] how much each dot
 * pulses (0..1), [glow] how soft the edge is (0 hard disc, 1 all halo). The same [seed] always gives the same field.
 */
@Serializable
data class Particles(
    val kind: ParticleKind = ParticleKind.FLOAT,
    val count: Int = 60,
    val sizeFraction: Float = 0.004f,
    val speed: Float = 1f,
    val twinkle: Float = 0.6f,
    val glow: Float = 0.7f,
    val seed: Int = 7,
) {
    companion object {
        const val GOLD = 0xFFFFC94DL
        val PRESETS: List<Triple<String, Particles, Int>> = listOf(
            Triple("Gold dust", Particles(count = 70, sizeFraction = 0.0035f, speed = 0.8f), GOLD.toInt()),
            Triple("Fireflies", Particles(count = 28, sizeFraction = 0.006f, speed = 0.6f, twinkle = 1f, glow = 1f), 0xFFE8FF6B.toInt()),
            Triple("Snow", Particles(ParticleKind.FALL, count = 90, sizeFraction = 0.004f, speed = 1f, twinkle = 0.2f, glow = 0.4f), 0xFFFFFFFF.toInt()),
            Triple("Embers", Particles(ParticleKind.RISE, count = 50, sizeFraction = 0.003f, speed = 2.2f, twinkle = 0.8f, glow = 0.8f), 0xFFFF7A1A.toInt()),
        )
    }
}

/** One dot at one moment: centre and radius in fractions of the frame (radius of the frame height), opacity 0..1. */
data class Dot(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/** Pure maths of [Particles]: where every dot is at a time, with no random state, so preview and export agree. */
object ParticleMath {
    const val MAX_COUNT = 300

    /** Stable pseudo-random number in 0..1 for dot [i], channel [ch]. */
    private fun rnd(seed: Int, i: Int, ch: Int): Float {
        var h = seed * 374761393 + i * 668265263 + ch * 2147483647
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777216f
    }

    /** Dots at [localUs] into the layer; [aspect] is frame width / height (horizontal sway is corrected by it). */
    fun dots(p: Particles, localUs: Long, aspect: Float): List<Dot> {
        val t = localUs / 1_000_000f
        val n = p.count.coerceIn(0, MAX_COUNT)
        return List(n) { i ->
            // Each dot has its own pace, start phase, sway and size.
            val pace = (0.5f + rnd(p.seed, i, 0)) * p.speed * 0.05f
            val phase = rnd(p.seed, i, 1)
            val sway = (0.01f + 0.03f * rnd(p.seed, i, 2)) / aspect.coerceAtLeast(0.2f) * 1.8f
            val swayRate = 0.4f + rnd(p.seed, i, 3) * 0.9f
            val baseX = rnd(p.seed, i, 4)
            val run = ((phase + t * pace) % 1f + 1f) % 1f
            val y = when (p.kind) {
                ParticleKind.FALL -> run
                else -> 1f - run
            }
            val x = baseX + sway * sin(2 * PI.toFloat() * (t * swayRate * 0.25f + phase))
            val size = p.sizeFraction * (0.5f + 1.2f * rnd(p.seed, i, 5))
            var radius = size
            // Embers shrink as they rise; every dot fades at the top and bottom edge so none pops in.
            if (p.kind == ParticleKind.RISE) radius *= (1f - 0.7f * run)
            val edge = minOf(run, 1f - run).coerceIn(0f, 0.12f) / 0.12f
            val pulse = 1f - p.twinkle.coerceIn(0f, 1f) * 0.5f * (1f + cos(2 * PI.toFloat() * (t * (0.5f + rnd(p.seed, i, 6) * 1.5f) + phase)))
            Dot(((x % 1f) + 1f) % 1f, y, radius, (edge * pulse).coerceIn(0f, 1f))
        }
    }
}
