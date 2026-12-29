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
    /** Playback speed and ramp (P2-03). Timeline duration follows from it. */
    val speed: Speed = Speed(),
    /** Color grade and LUT (P2-04). */
    val color: ColorAdjust = ColorAdjust(),
    /** Video effects in apply order (P2-10). */
    val effects: List<ClipEffect> = emptyList(),
    /**
     * Transition into the next adjacent clip on this track (P2-11). With no clip directly after, it is a tail
     * transition out to black over its full length (N-34).
     */
    val transitionOut: Transition? = null,
    /** Head transition in from black (N-34); used only when no clip ends right where this one starts. */
    val transitionHead: Transition? = null,
    /** Green-screen key, for layer clips (P2-05b). */
    val chromaKey: ChromaKey? = null,
    /** Fades, EQ and ducking (P2-07). */
    val audio: AudioFx = AudioFx(),
    /** Shape mask (P2-12). */
    val mask: Mask? = null,
    /** Color tag shown on the timeline (P2-17), ARGB; null = none. */
    val tag: Int? = null,
    /** Main-track clip this layer/audio clip is linked to (P2-17b): it moves when that clip moves. */
    val anchorId: String? = null,
    /** How a layer mixes with what is under it (P2-05d). Only overlay-track clips use it. */
    val blend: BlendMode = BlendMode.NORMAL,
    /** Ken Burns pan and zoom (P3-07); never set together with [parallax]. */
    val kenBurns: KenBurns? = null,
    /** 2.5D parallax from a depth map (P3-07); never set together with [kenBurns]. */
    val parallax: Parallax? = null,
    /** Zoom of one picked subject only (P3-07b); never set together with [kenBurns] or [parallax]. */
    val subjectZoom: SubjectZoom? = null,
    /** Background canvas behind a main-track clip (N-07); null = black bars. */
    val canvas: Canvas? = null,
    /** Text/watermark removal areas (P3-08b); null = none. */
    val erase: Erase? = null,
    /** AI background removal (N-09); null = none. */
    val cutout: Cutout? = null,
    /** Cinematic focus (depth blur and focus pull); null = none. */
    val focus: Focus? = null,
    /** Face retouch (N-44); null = none. */
    val retouch: Retouch? = null,
    /** More masks combined with [mask] by their [Mask.op] (N-30); not keyframed. Needs [mask] set. */
    val extraMasks: List<Mask> = emptyList(),
    /** Clips sharing a link id are split and deleted together (see [Links]); null = not linked. */
    val linkId: String? = null,
) {
    init {
        require(startUs >= 0) { "Clip $id starts before 0" }
        require(sourceEndUs > sourceStartUs) { "Clip $id has non-positive duration" }
    }

    /** Length of the source range used. */
    val sourceDurationUs: Long get() = sourceEndUs - sourceStartUs

    /** Length on the timeline, after speed. */
    val durationUs: Long get() = speed.timeOf(sourceEndUs) - speed.timeOf(sourceStartUs)
    val endUs: Long get() = startUs + durationUs

    operator fun contains(timeUs: Long): Boolean = timeUs in startUs until endUs

    /** Source time shown at timeline time [timelineUs], clamped to the clip. */
    fun sourceAt(timelineUs: Long): Long =
        sourceFor(timelineUs.coerceIn(startUs, endUs)).coerceIn(sourceStartUs, sourceEndUs)

    /** Source time for timeline time [timelineUs], extrapolated past the clip edges (for trims). */
    fun sourceFor(timelineUs: Long): Long = speed.sourceAfter(sourceStartUs, timelineUs - startUs)

    /** Timeline time where source time [sourceUs] is shown. */
    fun timelineAt(sourceUs: Long): Long = startUs + speed.timeOf(sourceUs) - speed.timeOf(sourceStartUs)
}

@Serializable
data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip> = emptyList(),
    /** Locked tracks are never changed by edits, including ripple edits on other tracks. */
    val locked: Boolean = false,
    val muted: Boolean = false,
    /** Mixer (P2-19): lane level in dB, [MIN_GAIN_DB]..[MAX_GAIN_DB]. Additive fields, no schema bump. */
    val gainDb: Float = 0f,
    /** Mixer solo: while any lane is soloed, only soloed lanes are heard. */
    val solo: Boolean = false,
    /** Mixer mute: silences the lane's sound but keeps its picture (unlike [muted], which hides the track). */
    val audioMuted: Boolean = false,
) {
    init {
        require(gainDb in MIN_GAIN_DB..MAX_GAIN_DB) { "Lane gain out of range" }
    }

    /** Clips sorted by start time. Invariant: clips on one track never overlap. */
    val sortedClips: List<Clip> get() = clips.sortedBy { it.startUs }

    companion object {
        const val MIN_GAIN_DB = -60f
        const val MAX_GAIN_DB = 12f
    }
}

@Serializable
data class Timeline(
    val tracks: List<Track>,
    val frameRate: FrameRate = FrameRate.FPS_30,
    /** When true, edits that change a clip's length shift later clips on unlocked tracks. */
    val rippleEnabled: Boolean = true,
    /** Magnetic snapping of drags and trims to edges, playhead and markers (P2-17). */
    val snapEnabled: Boolean = true,
    /** How new media lands on the main track (P2-17). */
    val editMode: EditMode = EditMode.APPEND,
    val markers: List<Marker> = emptyList(),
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
