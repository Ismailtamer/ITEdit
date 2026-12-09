package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Timeline
import kotlinx.serialization.Serializable

/** Contents of `project.json` inside a `.itedit` bundle. Bump [ProjectCodec.CURRENT_SCHEMA] on breaking change. */
@Serializable
data class ProjectDocument(
    val schemaVersion: Int = ProjectCodec.CURRENT_SCHEMA,
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val modifiedAtMs: Long,
    val timeline: Timeline,
    /** Every media item referenced by a clip's `mediaId`. */
    val media: List<MediaRef> = emptyList(),
    /** Subtitle cues per subtitle track id. Cue times are timeline microseconds. */
    val subtitles: Map<String, List<SubtitleCue>> = emptyMap(),
) {
    fun mediaById(id: String): MediaRef? = media.firstOrNull { it.id == id }

    /** Media ids used by clips but missing from [media]: always a bug, checked on save and load. */
    fun danglingMediaIds(): Set<String> {
        val known = media.mapTo(HashSet()) { it.id }
        return timeline.tracks.flatMap { t -> t.clips.map { it.mediaId } }
            .filterTo(HashSet()) { it !in known && !it.startsWith(SUBTITLE_MEDIA_PREFIX) }
    }

    companion object {
        /** Clips on subtitle tracks use `subtitle:<trackId>` as media id; they have no media file. */
        const val SUBTITLE_MEDIA_PREFIX = "subtitle:"
    }
}

enum class MediaKind { VIDEO, AUDIO, IMAGE }

/**
 * A source file. [originalUri] is the persisted SAF/Photo Picker URI; [bundledPath] is set once the file is
 * copied into the bundle ("Collect media"), relative to the bundle root, e.g. `media/clip1.mp4`.
 * Probe fields feed relink matching and export planning.
 */
@Serializable
data class MediaRef(
    val id: String,
    val kind: MediaKind,
    val displayName: String,
    val originalUri: String,
    val bundledPath: String? = null,
    val proxyPath: String? = null,
    val sizeBytes: Long = -1,
    val durationUs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val frameRateMilli: Int = 0,
    val audioSampleRate: Int = 0,
    val isHdr: Boolean = false,
    /** Display rotation from the container (0, 90, 180, 270). Additive field: no schema bump needed. */
    val rotationDegrees: Int = 0,
)
