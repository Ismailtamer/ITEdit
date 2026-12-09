package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind

/** What a picked file is, decided from MIME type first and file extension second. */
enum class ImportType { VIDEO, AUDIO, IMAGE, SUBTITLE, FONT, UNSUPPORTED }

object MediaTypes {
    private val video = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "3g2")
    private val audio = setOf("mp3", "wav", "flac", "aac", "m4a", "ogg", "opus")
    private val image = setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp")
    private val subtitle = setOf("srt", "vtt")
    private val font = setOf("ttf", "otf")

    fun classify(mimeType: String?, fileName: String): ImportType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        // Extension wins for formats that providers often report as octet-stream or text/plain.
        when (ext) {
            in subtitle -> return ImportType.SUBTITLE
            in font -> return ImportType.FONT
        }
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime.startsWith("video/") -> ImportType.VIDEO
            mime.startsWith("audio/") -> ImportType.AUDIO
            mime.startsWith("image/") -> ImportType.IMAGE
            ext in video -> ImportType.VIDEO
            ext in audio -> ImportType.AUDIO
            ext in image -> ImportType.IMAGE
            else -> ImportType.UNSUPPORTED
        }
    }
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

    fun place(doc: ProjectDocument, items: List<MediaRef>, atUs: Long, newId: () -> String): Result {
        var tracks = doc.timeline.tracks
        val media = doc.media.toMutableList()
        val added = mutableListOf<String>()
        val skipped = mutableListOf<MediaRef>()
        val frameRate = doc.timeline.frameRate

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
                val index = tracks.indexOfFirst { t ->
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
                // Next frame boundary at or after the current end, so the new cut stays frame-aligned.
                val end = main.clips.maxOfOrNull { it.endUs } ?: 0L
                val start = if (frameRate.snap(end) == end) end else frameRate.timeOfFrame(frameRate.frameAt(end) + 1)
                val clip = Clip(clipId, ref.id, start, 0, durationUs)
                tracks = tracks.mapIndexed { i, t -> if (i == index) t.copy(clips = t.clips + clip) else t }
            }
            if (media.none { it.id == ref.id }) media += ref
            added += clipId
        }
        val updated = doc.copy(timeline = doc.timeline.copy(tracks = tracks), media = media)
        return Result(updated, added, skipped)
    }

    private fun overlaps(a: Clip, b: Clip) = a.startUs < b.endUs && b.startUs < a.endUs
}
