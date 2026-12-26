package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 3D look of a text: tilt and perspective (static, or turning like a turntable) and an extruded body with a
 * darker back. Part of [TextFx], so it stacks with styles, kinetic motion and the other effects. Angles are degrees,
 * spin speeds are degrees per second, [extrude] is the depth in text heights. All fields default to "off".
 */
@Serializable
data class Depth3D(
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    val spinX: Float = 0f,
    val spinY: Float = 0f,
    /** 0..1: how strong the perspective is (0 = nearly flat, 1 = close camera). */
    val perspective: Float = 0.5f,
    val extrude: Float = 0f,
    /** Direction the body extends, degrees (0 right, 90 down). */
    val extrudeAngle: Float = 45f,
    val extrudeColor: Int = 0xFF2B2B2B.toInt(),
    /** 0..1: how much darker the back of the body gets. */
    val shade: Float = 0.5f,
) {
    val isOn: Boolean get() = tiltX != 0f || tiltY != 0f || spinX != 0f || spinY != 0f || extrude > 0f

    companion object {
        val PRESETS: List<Pair<String, Depth3D>> = listOf(
            "Extrude" to Depth3D(extrude = 0.12f),
            "Deep extrude" to Depth3D(extrude = 0.3f, extrudeAngle = 60f, shade = 0.7f),
            "Soft shadow" to Depth3D(extrude = 0.06f, extrudeAngle = 120f, shade = 0.3f),
            "Gold block" to Depth3D(extrude = 0.15f, extrudeColor = 0xFFB8860B.toInt(), shade = 0.6f),
            "Tilt left" to Depth3D(tiltY = -35f, tiltX = 8f, extrude = 0.08f, extrudeAngle = 20f),
            "Tilt right" to Depth3D(tiltY = 35f, tiltX = 8f, extrude = 0.08f, extrudeAngle = 160f),
            "Lean back" to Depth3D(tiltX = -45f, perspective = 0.7f),
            "Turntable" to Depth3D(spinY = 60f, extrude = 0.1f),
            "Tumble" to Depth3D(spinX = 50f, spinY = 30f, perspective = 0.7f),
        )
    }
}

/** Pure maths of [Depth3D]. */
object Depth3DMath {
    /** Rotation about X and Y in degrees at [timeSec] (tilt plus spin), kept within -180..180. */
    fun angles(d: Depth3D, timeSec: Float): Pair<Float, Float> = wrap(d.tiltX + d.spinX * timeSec) to wrap(d.tiltY + d.spinY * timeSec)

    private fun wrap(a: Float): Float {
        val x = a % 360f
        return if (x > 180f) x - 360f else if (x < -180f) x + 360f else x
    }

    /** Layers of the extruded body: one per 2.5 % of a text height of depth, at most 12. */
    fun steps(d: Depth3D): Int = Math.ceil((d.extrude.coerceIn(0f, 1f) * 40f).toDouble()).toInt().coerceIn(0, 12)

    /** Offset in pixels of body layer [i] of [steps] (1 = just behind the face, [steps] = the back). */
    fun offset(d: Depth3D, i: Int, steps: Int, size: Float): Pair<Float, Float> {
        if (steps <= 0) return 0f to 0f
        val len = d.extrude * size * i / steps
        val a = d.extrudeAngle * PI.toFloat() / 180f
        return cos(a) * len to sin(a) * len
    }

    /** How dark layer [i] of [steps] is, 0 (face colour) to [Depth3D.shade] at the back. */
    fun darkness(d: Depth3D, i: Int, steps: Int): Float = if (steps <= 0) 0f else d.shade.coerceIn(0f, 1f) * i / steps

    /** Camera distance in pixels for text [size] tall: closer for stronger perspective. */
    fun focal(d: Depth3D, size: Float): Float = size * (14f - 10f * d.perspective.coerceIn(0f, 1f))

    /** Where the corner (x, y) relative to the centre lands after turning by [ax] about X and [ay] about Y, seen from [focal] away. */
    fun project(x: Float, y: Float, ax: Float, ay: Float, focal: Float): Pair<Float, Float> {
        val rx = ax * PI.toFloat() / 180f
        val ry = ay * PI.toFloat() / 180f
        val y1 = y * cos(rx)
        val z1 = y * sin(rx)
        val x2 = x * cos(ry) + z1 * sin(ry)
        val z2 = -x * sin(ry) + z1 * cos(ry)
        val s = focal / (focal - z2.coerceAtMost(focal * 0.8f))
        return x2 * s to y1 * s
    }
}
