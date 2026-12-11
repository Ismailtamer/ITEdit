package dev.itedit.core.project

import dev.itedit.core.timeline.TrackKind
import kotlinx.serialization.Serializable

/**
 * The video's cover (VN-style): a moment of the timeline or a picked photo, with optional text on top. It is
 * embedded in MP4/M4A exports as cover art (galleries show it as the thumbnail) and is the project's home cover.
 * A picked photo lives in app storage (`files/covers/<projectId>-source.jpg`), not in the bundle.
 */
@Serializable
data class VideoCover(
    /** Timeline time of the cover frame. Ignored when [fromImage]. */
    val atUs: Long = 0,
    val fromImage: Boolean = false,
    val text: String = "",
    val textPosition: CoverTextPosition = CoverTextPosition.BOTTOM,
    /** ARGB. */
    val textColor: Long = 0xFFFFFFFF,
) {
    val hasText: Boolean get() = text.isNotBlank()

    companion object {
        val TEXT_COLORS = listOf(0xFFFFFFFF, 0xFF111111, 0xFFFFD60A, 0xFFFF3B30, 0xFF34C759, 0xFF0A84FF)

        /** Clamps [atUs] into a timeline of [durationUs] so the frame always exists, even after trims. */
        fun frameUs(atUs: Long, durationUs: Long): Long =
            if (durationUs <= 0) 0 else atUs.coerceIn(0, maxOf(0, durationUs - FRAME_MARGIN_US))

        /**
         * The source picture shown at timeline [atUs]: the main-track visual clip there, else the topmost overlay.
         * Null: nothing visual at that moment (a gap or audio only).
         */
        fun sourceAt(doc: ProjectDocument, atUs: Long): ProjectLibrary.CoverPoint? {
            val visual = setOf(MediaKind.VIDEO, MediaKind.IMAGE)
            val tracks = doc.timeline.tracks.filter { it.kind == TrackKind.VIDEO && !it.muted } +
                doc.timeline.tracks.filter { it.kind == TrackKind.OVERLAY && !it.muted }.reversed()
            for (track in tracks) {
                val clip = track.clips.firstOrNull { atUs in it && doc.mediaById(it.mediaId)?.kind in visual } ?: continue
                val media = doc.mediaById(clip.mediaId) ?: continue
                return ProjectLibrary.CoverPoint(media, if (media.kind == MediaKind.IMAGE) 0 else clip.sourceAt(atUs))
            }
            return null
        }

        /** Text box for a cover of [width] x [height]: size in px and the vertical centre of the text block. */
        fun textLayout(width: Int, height: Int, position: CoverTextPosition): TextLayout {
            val short = minOf(width, height)
            val size = short * TEXT_SIZE_OF_SHORT_SIDE
            val margin = height * EDGE_MARGIN
            val centerY = when (position) {
                CoverTextPosition.TOP -> margin
                CoverTextPosition.MIDDLE -> height / 2f
                CoverTextPosition.BOTTOM -> height - margin
            }
            return TextLayout(textSizePx = size, maxWidthPx = (width * 0.86f).toInt(), anchorY = centerY, position = position)
        }

        /** Covers are snapped one frame (at 30 fps) inside the end, where decoders return nothing. */
        private const val FRAME_MARGIN_US = 33_334L
        private const val TEXT_SIZE_OF_SHORT_SIDE = 0.09f
        private const val EDGE_MARGIN = 0.08f
    }

    /** [anchorY] is the top of the block for TOP, its centre for MIDDLE and its bottom for BOTTOM. */
    data class TextLayout(val textSizePx: Float, val maxWidthPx: Int, val anchorY: Float, val position: CoverTextPosition) {
        fun topFor(blockHeight: Int): Float = when (position) {
            CoverTextPosition.TOP -> anchorY
            CoverTextPosition.MIDDLE -> anchorY - blockHeight / 2f
            CoverTextPosition.BOTTOM -> anchorY - blockHeight
        }
    }
}

@Serializable
enum class CoverTextPosition(val label: String) { TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom") }
