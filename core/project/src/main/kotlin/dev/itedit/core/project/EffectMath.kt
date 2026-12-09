package dev.itedit.core.project

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/** Time curves for the motion and light effects (P2-10). Pure so they are tested and identical in preview and export. */
object EffectMath {
    private fun sec(timeUs: Long) = timeUs / 1_000_000.0

    /** Handheld shake: (dx, dy) in NDC and rotation in degrees. Sum of incommensurate sines, so it never loops visibly. */
    fun shake(timeUs: Long, intensity: Float): Triple<Float, Float, Float> {
        val t = sec(timeUs)
        val a = intensity * 0.035
        val dx = a * (sin(t * 13.1) * 0.6 + sin(t * 29.7 + 1.3) * 0.4)
        val dy = a * (sin(t * 11.3 + 0.7) * 0.6 + sin(t * 31.9 + 2.1) * 0.4)
        val rot = intensity * 1.5 * sin(t * 7.7 + 0.4)
        return Triple(dx.toFloat(), dy.toFloat(), rot.toFloat())
    }

    /** Extra zoom needed so shake never shows the frame edge. */
    fun shakeZoom(intensity: Float): Float = 1f + intensity * 0.09f

    /** Beat-like zoom: 1 at rest, up to 1 + 0.12 * intensity, twice a second. */
    fun zoomPulse(timeUs: Long, intensity: Float): Float {
        val phase = (sec(timeUs) * 2.0) % 1.0
        val kick = (1.0 - phase).let { it * it * it }
        return (1.0 + 0.12 * intensity * kick).toFloat()
    }

    /** Flash brightness added (0..1): sharp white flash every 0.8 s that decays fast. */
    fun flash(timeUs: Long, intensity: Float): Float {
        val phase = (sec(timeUs) / 0.8) % 1.0
        val decay = (1.0 - phase * 4.0).coerceAtLeast(0.0)
        return (intensity * decay * decay).toFloat()
    }

    /** Glitch strength at a moment: bursts that switch on and off a few times a second. */
    fun glitchBurst(timeUs: Long, intensity: Float): Float {
        val slot = (sec(timeUs) * 8.0).toLong()
        val h = hash(slot)
        return if (h < 0.35 + 0.4 * intensity) (intensity * (0.4 + h)).toFloat() else 0f
    }

    /** Deterministic 0..1 hash for an integer. */
    fun hash(n: Long): Double {
        val x = sin(n * 12.9898 + 78.233) * 43758.5453
        return abs(x - floor(x))
    }
}
