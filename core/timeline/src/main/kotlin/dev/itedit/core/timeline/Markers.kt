package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** A named point on the timeline (P2-17). Markers stay put when clips ripple. */
@Serializable
data class Marker(val id: String, val timeUs: Long, val label: String = "", val color: Int = DEFAULT_COLOR) {
    companion object {
        const val DEFAULT_COLOR = 0xFFFFC107.toInt()
    }
}

/** Where new main-track media goes (P2-17): after the last clip, pushed in at the playhead, or over what's there. */
@Serializable
enum class EditMode(val label: String) { APPEND("Append"), INSERT("Insert"), OVERWRITE("Overwrite") }

/** Clip color tags (P2-17), ARGB. */
object ClipTags {
    val COLORS = listOf(
        0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
        0xFF00ACC1.toInt(), 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFF757575.toInt(),
    )
}
