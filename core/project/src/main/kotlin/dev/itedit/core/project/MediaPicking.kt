package dev.itedit.core.project

/** Tabs of the in-app media picker. [mimeTypes] filter "other apps" and the system file browser for that tab. */
enum class PickerTab(val label: String, val mimeTypes: List<String>) {
    VIDEOS("Videos", listOf("video/*")),
    IMAGES("Images", listOf("image/*")),
    AUDIO("Audio", listOf("audio/*")),
    FILES(
        "Files",
        // Subtitle files are reported under many types, so the file browser shows text and unknown files too.
        MediaTypes.SUBTITLE_MIME_TYPES.toList() + listOf("text/plain", "application/octet-stream", "font/ttf", "font/otf"),
    ),
}

/**
 * Ordered multi-selection, as in the CapCut/VN pickers: items are numbered in the order they were tapped and
 * imported in that order. Immutable, so Compose state can hold it directly.
 */
data class PickerSelection(val keys: List<String> = emptyList()) {
    val size: Int get() = keys.size

    fun toggle(key: String): PickerSelection =
        if (key in keys) PickerSelection(keys - key) else PickerSelection(keys + key)

    /** 1-based position shown on the thumbnail, or 0 when not selected. */
    fun numberOf(key: String): Int = keys.indexOf(key) + 1

    fun clear(): PickerSelection = PickerSelection()
}

/** "1:05", "12:00", "1:02:03" for duration badges; [us] in microseconds. */
fun formatBadgeDuration(us: Long): String {
    val total = (us.coerceAtLeast(0) + 500_000) / 1_000_000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
