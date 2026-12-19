package dev.itedit.core.project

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
    /**
     * Caption text by caption media id (`subtitle:<id>`). Timing lives in the subtitle-track clips that use that
     * media id, so every timeline edit (move, trim, ripple, split) carries captions along. See [Captions].
     */
    val captions: Map<String, String> = emptyMap(),
    /** Speaker label by caption media id, e.g. "Speaker 1" or a name the user typed. Additive: no schema bump. */
    val captionSpeakers: Map<String, String> = emptyMap(),
    /** Own colour, size and case per speaker label ([SpeakerLook]); a missing speaker uses the track style. Additive. */
    val speakerLooks: Map<String, SpeakerLook> = emptyMap(),
    /** Per-caption position/size/rotation by caption clip id ([Captions.setPlacement]). Additive: no schema bump. */
    val captionPlacements: Map<String, CaptionPlacement> = emptyMap(),
    /** Caption style per subtitle track id. */
    val subtitleStyles: Map<String, SubtitleStyle> = emptyMap(),
    /** Text titles by title media id (`title:<id>`), see [Titles]. Additive: no schema bump. */
    val titles: Map<String, TitleStyle> = emptyMap(),
    /** Spoken words by media id, in source time, kept by auto captions for filler cuts ([Fillers]). Additive. */
    val words: Map<String, List<SpokenWord>> = emptyMap(),
    /** Cover chosen in the editor ([VideoCover]); null uses the automatic cover. Additive: no schema bump. */
    val cover: VideoCover? = null,
    /** How simultaneous subtitle tracks are positioned on screen ([BilingualMode]). Additive: no schema bump. */
    val bilingualMode: BilingualMode = BilingualMode.STACKED_BOTTOM,
    /** Subtitle track IDs that hold translated captions (source word timings must not be zipped onto them). Additive. */
    val translatedTracks: Set<String> = emptySet(),
    /** Paired cue links: translated caption clip id -> source caption clip id. Additive: no schema bump. */
    val captionPairs: Map<String, String> = emptyMap(),
    /** Caption clip IDs locked by the user so regeneration/re-translation won't overwrite them. Additive. */
    val captionLocks: Set<String> = emptySet(),
) {
    fun mediaById(id: String): MediaRef? = media.firstOrNull { it.id == id }

    /** Media ids used by clips but missing from [media]: always a bug, checked on save and load. */
    fun danglingMediaIds(): Set<String> {
        val known = media.mapTo(HashSet()) { it.id }
        return timeline.tracks.flatMap { t -> t.clips.map { it.mediaId } }
            .filterTo(HashSet()) { it !in known && !it.startsWith(SUBTITLE_MEDIA_PREFIX) && !it.startsWith(TITLE_MEDIA_PREFIX) }
    }

    companion object {
        /** Clips on subtitle tracks use `subtitle:<captionId>` as media id; they have no media file. */
        const val SUBTITLE_MEDIA_PREFIX = "subtitle:"

        /** Clips on text tracks use `title:<id>` as media id; their text and look live in [titles]. */
        const val TITLE_MEDIA_PREFIX = "title:"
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
