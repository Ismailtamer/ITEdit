package dev.itedit.core.project

import dev.itedit.core.timeline.TransitionKind
import kotlin.math.abs

/**
 * Where a transition is at overall progress p (0 = start of the outgoing clip's tail, 0.5 = the cut,
 * 1 = end of the incoming clip's head). Pure so preview and export match (P2-11).
 */
data class TransitionFrame(
    val scale: Float = 1f,
    val rotation: Float = 0f,
    /** Offset in NDC (frame half-widths / half-heights), y down. */
    val dx: Float = 0f,
    val dy: Float = 0f,
    /** -1 = black, 0 = unchanged, 1 = white. */
    val light: Float = 0f,
    /** 0..1 strength for blur and glitch shaders. */
    val blur: Float = 0f,
    val glitch: Float = 0f,
)

object TransitionMath {
    fun frame(kind: TransitionKind, p: Float): TransitionFrame {
        val x = p.coerceIn(0f, 1f)
        val peak = 1f - abs(2f * x - 1f) // 0 at both ends, 1 at the cut
        val smooth = peak * peak * (3f - 2f * peak)
        val outgoing = x < 0.5f
        val half = if (outgoing) x * 2f else (1f - x) * 2f // 0 at the far end, 1 at the cut
        val eased = half * half
        return when (kind) {
            TransitionKind.FADE_BLACK -> TransitionFrame(light = -smooth)
            TransitionKind.FLASH_WHITE -> TransitionFrame(light = smooth)
            TransitionKind.ZOOM_IN -> TransitionFrame(scale = 1f + 1.2f * eased, light = 0.35f * eased * eased, blur = 0.6f * eased)
            TransitionKind.ZOOM_OUT -> TransitionFrame(scale = 1f - 0.45f * eased, light = -0.6f * eased * eased)
            TransitionKind.SPIN -> TransitionFrame(
                rotation = (if (outgoing) 1f else -1f) * 180f * eased,
                scale = 1f + 0.4f * eased,
                blur = 0.4f * eased,
            )
            TransitionKind.SLIDE_LEFT -> TransitionFrame(dx = (if (outgoing) -2f else 2f) * eased, blur = 0.3f * eased)
            TransitionKind.SLIDE_UP -> TransitionFrame(dy = (if (outgoing) -2f else 2f) * eased, blur = 0.3f * eased)
            TransitionKind.BLUR -> TransitionFrame(blur = smooth)
            TransitionKind.GLITCH -> TransitionFrame(glitch = smooth, dx = 0.03f * smooth * if (outgoing) 1f else -1f)
            TransitionKind.GL -> TransitionFrame() // drawn by the shader named in Transition.gl
        }
    }
}
