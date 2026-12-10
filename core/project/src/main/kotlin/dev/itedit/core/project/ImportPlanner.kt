package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleFormats
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.EditMode
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind

/** What a picked file is, decided from MIME type first and file extension second. */
enum class ImportType { VIDEO, AUDIO, IMAGE, SUBTITLE, FONT, UNSUPPORTED }

object MediaTypes {
    // Containers Media3 1.11 can read (MP4/MOV, Matroska/WebM, MPEG-TS/PS, FLV, AVI, Ogg, MP3, ADTS, FLAC, WAV,
    // AMR, AC-3). Whether a file plays still depends on the phone having a decoder for its codecs.
    val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "3gp", "3g2", "ts", "mts", "m2ts", "mpg", "mpeg", "vob", "avi", "flv", "f4v",
    )
    val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "flac", "aac", "m4a", "m4b", "ogg", "oga", "opus", "amr", "awb", "3ga", "mka", "weba", "ac3", "eac3",
    )
    val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "jfif", "webp", "gif", "heic", "heif", "avif", "bmp")
    val SUBTITLE_EXTENSIONS = SubtitleFormats.EXTENSIONS
    val FONT_EXTENSIONS = setOf("ttf", "otf")

    fun classify(mimeType: String?, fileName: String): ImportType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        // Extension wins for formats that providers often report as octet-stream or text/plain.
        when (ext) {
            in SUBTITLE_EXTENSIONS -> return ImportType.SUBTITLE
            in FONT_EXTENSIONS -> return ImportType.FONT
        }
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime in SUBTITLE_MIME_TYPES -> ImportType.SUBTITLE
            mime.startsWith("video/") -> ImportType.VIDEO
            mime.startsWith("audio/") -> ImportType.AUDIO
            mime.startsWith("image/") -> ImportType.IMAGE
            ext in VIDEO_EXTENSIONS -> ImportType.VIDEO
            ext in AUDIO_EXTENSIONS -> ImportType.AUDIO
            ext in IMAGE_EXTENSIONS -> ImportType.IMAGE
            else -> ImportType.UNSUPPORTED
        }
    }

    /** MIME types providers use for subtitle files (many also report text/plain or octet-stream). */
    val SUBTITLE_MIME_TYPES = setOf("application/x-subrip", "text/vtt", "text/x-ssa", "text/x-ass", "text/x-sbv")
}

/**
 * Places newly probed media on the timeline:
 *  - video and images append to the end of the main video track (the magnetic track, see docs/UX.md),
 *  - audio goes on the first audio track that is free at [atUs], creating a new audio track if needed.
 * Locked tracks are never touched. Returns the updated document and the ids of the new clips.
 */
object ImportPlanner {
    const val DEFAULT_IMAGE_DURATION_US = 3_000_000L

    data class Result(val document: ProjectDocument, val newClipIds: List<String>, val skipped: List<MediaRef>)

    fun place(doc: ProjectDocument, items: List<MediaRef>, atUs: Long, newId: () -> String): Result =
        place(doc, items, atUs, null, newId)

    /** [audioTrackId]: audio lane to use first when the clip fits there (the lane's + button). */
    fun place(doc: ProjectDocument, items: List<MediaRef>, atUs: Long, audioTrackId: String?, newId: () -> String): Result {
        var tracks = doc.timeline.tracks
        val media = doc.media.toMutableList()
        val added = mutableListOf<String>()
        val skipped = mutableListOf<MediaRef>()
        val frameRate = doc.timeline.frameRate
        var cursor = atUs

        for (ref in items) {
            val durationUs = when (ref.kind) {
                MediaKind.IMAGE -> DEFAULT_IMAGE_DURATION_US
                else -> ref.durationUs
            }
            if (durationUs <= 0) { skipped += ref; continue }
            val clipId = newId()
            if (ref.kind == MediaKind.AUDIO) {
                val start = frameRate.snap(atUs.coerceAtLeast(0))
                val clip = Clip(clipId, ref.id, start, 0, durationUs)
                val index = tracks.preferredIndex(audioTrackId) { t ->
                    t.kind == TrackKind.AUDIO && !t.locked && t.clips.none { overlaps(it, clip) }
                }
                tracks = if (index >= 0) {
                    tracks.mapIndexed { i, t -> if (i == index) t.copy(clips = t.clips + clip) else t }
                } else {
                    val n = tracks.count { it.kind == TrackKind.AUDIO } + 1
                    tracks + Track("a$n-${clipId.take(6)}", TrackKind.AUDIO, listOf(clip))
                }
            } else {
                val index = tracks.indexOfFirst { it.kind == TrackKind.VIDEO && !it.locked }
                if (index < 0) { skipped += ref; continue }
                val main = tracks[index]
                val mode = doc.timeline.editMode
                val start = if (mode == EditMode.APPEND) {
                    // Next frame boundary at or after the current end, so the new cut stays frame-aligned.
                    val end = main.clips.maxOfOrNull { it.endUs } ?: 0L
                    if (frameRate.snap(end) == end) end else frameRate.timeOfFrame(frameRate.frameAt(end) + 1)
                } else {
                    // Insert/Overwrite (P2-17) land at the playhead, which moves past each item.
                    frameRate.snap(cursor.coerceAtLeast(0))
                }
                val clip = Clip(clipId, ref.id, start, 0, durationUs)
                var tl = doc.timeline.copy(tracks = tracks)
                tl = when (mode) {
                    EditMode.APPEND -> tl
                    EditMode.INSERT -> Edits.insertGap(tl, start, clip.durationUs, newId)
                    EditMode.OVERWRITE -> Edits.clearRange(tl, main.id, start, start + clip.durationUs, newId)
                }
                tracks = tl.tracks.map { t -> if (t.id == main.id) t.copy(clips = t.clips + clip) else t }
                cursor = clip.endUs
            }
            if (media.none { it.id == ref.id }) media += ref
            added += clipId
        }
        val updated = doc.copy(timeline = doc.timeline.copy(tracks = tracks), media = media)
        return Result(updated, added, skipped)
    }

    /** Default size of a new picture-in-picture layer, as a fraction of the frame. */
    const val OVERLAY_SCALE = 0.5f

    /**
     * Places videos and images as picture-in-picture layers at [atUs] (P2-05): on the first overlay track with
     * room (trying [trackId] first), else on a new overlay track above the others. Audio files are skipped.
     */
    fun placeOverlay(doc: ProjectDocument, items: List<MediaRef>, atUs: Long, newId: () -> String): Result =
        placeOverlay(doc, items, atUs, null, newId)

    /** Same, trying the overlay lane [trackId] first. */
    fun placeOverlay(doc: ProjectDocument, items: List<MediaRef>, atUs: Long, trackId: String?, newId: () -> String): Result {
        var tracks = doc.timeline.tracks
        val media = doc.media.toMutableList()
        val added = mutableListOf<String>()
        val skipped = mutableListOf<MediaRef>()
        val start = doc.timeline.frameRate.snap(atUs.coerceAtLeast(0))
        for (ref in items) {
            val durationUs = if (ref.kind == MediaKind.IMAGE) DEFAULT_IMAGE_DURATION_US else ref.durationUs
            if (ref.kind == MediaKind.AUDIO || durationUs <= 0) { skipped += ref; continue }
            val clipId = newId()
            val clip = Clip(clipId, ref.id, start, 0, durationUs, props = ClipProps(scale = Animated(OVERLAY_SCALE)))
            val index = tracks.preferredIndex(trackId) { t -> t.kind == TrackKind.OVERLAY && !t.locked && t.clips.none { overlaps(it, clip) } }
            tracks = if (index >= 0) {
                tracks.mapIndexed { i, t -> if (i == index) t.copy(clips = t.clips + clip) else t }
            } else {
                val n = tracks.count { it.kind == TrackKind.OVERLAY } + 1
                tracks + Track("o$n-${clipId.take(6)}", TrackKind.OVERLAY, listOf(clip))
            }
            if (media.none { it.id == ref.id }) media += ref
            added += clipId
        }
        return Result(doc.copy(timeline = doc.timeline.copy(tracks = tracks), media = media), added, skipped)
    }

    private fun overlaps(a: Clip, b: Clip) = a.startUs < b.endUs && b.startUs < a.endUs
}

/** Index of the track [preferId] when it [fits], else of the first track that fits; -1 when none does. */
internal fun List<Track>.preferredIndex(preferId: String?, fits: (Track) -> Boolean): Int {
    val preferred = indexOfFirst { it.id == preferId }
    if (preferred >= 0 && fits(this[preferred])) return preferred
    return indexOfFirst(fits)
}
