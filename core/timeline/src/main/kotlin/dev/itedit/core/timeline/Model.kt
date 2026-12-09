package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

@Serializable
enum class TrackKind { VIDEO, AUDIO, OVERLAY, TEXT, SUBTITLE }

/**
 * A clip places the [sourceStartUs, sourceEndUs) range of a media item on the timeline at [startUs].
 * Phase 1 only supports speed = 1.0; speed ramps arrive with keyframes in Phase 2.
 */
@Serializable
data class Clip(
    val id: String,
    val mediaId: String,
    val startUs: Long,
    val sourceStartUs: Long,
    val sourceEndUs: Long,
    /** Transform, opacity and volume, optionally keyframed (P2-01). Defaults keep old projects unchanged. */
    val props: ClipProps = ClipProps(),
) {
    init {
        require(startUs >= 0) { "Clip $id starts before 0" }
        require(sourceEndUs > sourceStartUs) { "Clip $id has non-positive duration" }
    }

    val durationUs: Long get() = sourceEndUs - sourceStartUs
    val endUs: Long get() = startUs + durationUs

    operator fun contains(timeUs: Long): Boolean = timeUs in startUs until endUs

    /** Source time shown at timeline time [timelineUs], clamped to the clip. */
    fun sourceAt(timelineUs: Long): Long = sourceStartUs + (timelineUs - startUs).coerceIn(0, durationUs)
}

@Serializable
data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip> = emptyList(),
    /** Locked tracks are never changed by edits, including ripple edits on other tracks. */
    val locked: Boolean = false,
    val muted: Boolean = false,
) {
    /** Clips sorted by start time. Invariant: clips on one track never overlap. */
    val sortedClips: List<Clip> get() = clips.sortedBy { it.startUs }
}

@Serializable
data class Timeline(
    val tracks: List<Track>,
    val frameRate: FrameRate = FrameRate.FPS_30,
    /** When true, edits that change a clip's length shift later clips on unlocked tracks. */
    val rippleEnabled: Boolean = true,
) {
    val durationUs: Long get() = tracks.flatMap { it.clips }.maxOfOrNull { it.endUs } ?: 0L

    fun track(id: String): Track = tracks.firstOrNull { it.id == id } ?: throw EditException("No track $id")

    fun findClip(clipId: String): Pair<Track, Clip> {
        for (t in tracks) t.clips.firstOrNull { it.id == clipId }?.let { return t to it }
        throw EditException("No clip $clipId")
    }

    companion object {
        fun empty(frameRate: FrameRate = FrameRate.FPS_30) = Timeline(
            tracks = listOf(
                Track("v1", TrackKind.VIDEO),
                Track("a1", TrackKind.AUDIO),
                Track("s1", TrackKind.SUBTITLE),
            ),
            frameRate = frameRate,
        )
    }
}

class EditException(message: String) : IllegalStateException(message)
