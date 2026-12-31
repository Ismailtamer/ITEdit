package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** Transition styles at a cut (P2-11). Each plays out on the tail of one clip and the head of the next. */
@Serializable
enum class TransitionKind(val label: String) {
    FADE_BLACK("Fade"),
    FLASH_WHITE("Flash"),
    ZOOM_IN("Zoom in"),
    ZOOM_OUT("Zoom out"),
    SPIN("Spin"),
    SLIDE_LEFT("Slide left"),
    SLIDE_UP("Slide up"),
    BLUR("Blur"),
    GLITCH("Glitch"),
    /** One of the bundled gl-transitions shaders, named by [Transition.gl]. */
    GL("Shader"),
}

/** A transition from this clip into the next adjacent clip on the same track. */
@Serializable
data class Transition(val kind: TransitionKind, val durationUs: Long = 500_000, val gl: String? = null) {
    init {
        require(durationUs in MIN_US..MAX_US) { "Transition length out of range" }
    }

    companion object {
        const val MIN_US = 100_000L
        const val MAX_US = 4_000_000L
        val DURATIONS = listOf(300_000L, 500_000L, 800_000L, 1_200_000L)
    }
}
