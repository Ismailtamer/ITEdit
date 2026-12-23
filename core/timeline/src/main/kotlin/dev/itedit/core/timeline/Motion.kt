package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * A view window over a picture (P3-07): its center in 0..1 picture coordinates (y down) and how far it is zoomed in
 * (1 = whole picture). The window always stays inside the picture; see `PhotoMotionMath`.
 */
@Serializable
data class ViewRect(val cx: Float = 0.5f, val cy: Float = 0.5f, val zoom: Float = 1f) {
    init {
        require(zoom in MIN_ZOOM..MAX_ZOOM) { "Zoom $zoom out of range" }
        require(cx in 0f..1f && cy in 0f..1f) { "View center out of range" }
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
    }
}

/** Ken Burns pan and zoom (P3-07): the view moves from [start] to [end] over the whole clip. */
@Serializable
data class KenBurns(val start: ViewRect, val end: ViewRect, val easing: Easing = Easing.EASE_IN_OUT)

/** Camera paths for 2.5D parallax (P3-07). */
@Serializable
enum class CameraMove(val label: String) {
    DOLLY_IN("Push in"),
    DOLLY_OUT("Pull out"),
    PAN_LEFT("Slide left"),
    PAN_RIGHT("Slide right"),
    RISE("Rise"),
    DESCEND("Descend"),
    ORBIT("Orbit"),
    SWAY("Sway"),
    VERTIGO("Vertigo"),
    PUSH_SLIDE("Push + slide"),
}

/**
 * 2.5D parallax (P3-07): the picture is split by an on-device depth map into [layers] layers that move at
 * different speeds along [move]. [focus] is the depth (0 far, 1 near) that stays still. [flipDepth] swaps near
 * and far when the depth model guessed wrong.
 */
@Serializable
data class Parallax(
    val move: CameraMove = CameraMove.DOLLY_IN,
    val strength: Float = 0.5f,
    val layers: Int = 3,
    val focus: Float = 0f,
    val easing: Easing = Easing.EASE_IN_OUT,
    val flipDepth: Boolean = false,
) {
    init {
        require(strength in 0f..1f) { "Parallax strength out of range" }
        require(layers in MIN_LAYERS..MAX_LAYERS) { "Parallax needs $MIN_LAYERS..$MAX_LAYERS layers" }
        require(focus in 0f..1f) { "Parallax focus out of range" }
    }

    companion object {
        const val MIN_LAYERS = 2
        const val MAX_LAYERS = 4
    }
}

/**
 * Subject-only zoom (P3-07b): the subject picked by the smart-cutout matte [matteId] grows from 1x to [zoom] (or shrinks
 * back, with [reverse]) about its own center while the rest of the photo stays put. Nothing is generated: the subject's
 * own pixels are only scaled, over the photo with the subject area filled from its surroundings.
 */
@Serializable
data class SubjectZoom(
    val matteId: String,
    val zoom: Float = 1.5f,
    val reverse: Boolean = false,
    val easing: Easing = Easing.EASE_IN_OUT,
) {
    init {
        require(zoom in 1f..MAX_ZOOM) { "Subject zoom out of range" }
    }

    companion object {
        const val MAX_ZOOM = 3f
    }
}
