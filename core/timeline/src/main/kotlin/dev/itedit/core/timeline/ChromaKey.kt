package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * Green/blue-screen key for a layer clip (P2-05b). Pixels near [color] (in chroma, ignoring brightness) become
 * transparent; [smoothness] softens the edge and [spill] removes the key color's tint from what stays.
 */
@Serializable
data class ChromaKey(
    val color: Int = GREEN,
    val similarity: Float = 0.35f,
    val smoothness: Float = 0.08f,
    val spill: Float = 0.5f,
) {
    init {
        require(similarity in 0f..1f && smoothness in 0f..1f && spill in 0f..1f) { "Chroma key value out of range" }
    }

    companion object {
        const val GREEN = 0xFF00B140.toInt()
        const val BLUE = 0xFF0047BB.toInt()
    }
}
