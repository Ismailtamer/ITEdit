package dev.itedit.core.project

import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.ChromaKey
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TrackKind

/**
 * Engine-neutral description of what to play or render, derived from a [ProjectDocument].
 * `core:media` turns it into a Media3 `Composition`; keeping the mapping here makes it unit-testable.
 */
data class RenderPlan(
    val video: List<Segment>,
    val audio: List<List<Segment>>,
    val durationUs: Long,
    /**
     * Picture-in-picture lanes (P2-05), bottom to top. Each is padded with gaps to [durationUs]; layer
     * transforms are applied by the compositor, not by item effects.
     */
    val overlays: List<List<Segment>> = emptyList(),
    /** Text titles (P2-09), bottom first, drawn over the composited video. */
    val titles: List<TitleLayer> = emptyList(),
    /** Timeline spans where main-track video plays sound; clips with ducking on dip under them (P2-07). */
    val duckRanges: List<LongRange> = emptyList(),
) {
    sealed interface Segment {
        val durationUs: Long
        data class Item(
            val media: MediaRef,
            val sourceStartUs: Long,
            val sourceEndUs: Long,
            /** Where the clip starts on the timeline; effects map frame times back to source time with it. */
            val timelineStartUs: Long = 0,
            val props: ClipProps = ClipProps(),
            val speed: Speed = Speed(),
            val color: ColorAdjust = ColorAdjust(),
            val effects: List<ClipEffect> = emptyList(),
            /** Transition from the previous clip, playing on this clip's head (P2-11). */
            val transitionIn: Transition? = null,
            /** Transition into the next clip, playing on this clip's tail. */
            val transitionOut: Transition? = null,
            val chromaKey: ChromaKey? = null,
            val audioFx: AudioFx = AudioFx(),
            val mask: Mask? = null,
            /** Extra masks combined with [mask] (N-30). */
            val extraMasks: List<Mask> = emptyList(),
            /** Mixer lane gain (P2-19) from the clip's track: level, mute and solo. */
            val laneGain: Float = 1f,
            /** Layer blend mode (P2-05d); NORMAL on the main track. */
            val blend: dev.itedit.core.timeline.BlendMode = dev.itedit.core.timeline.BlendMode.NORMAL,
            /** Photo motion (P3-07). */
            val kenBurns: dev.itedit.core.timeline.KenBurns? = null,
            val parallax: dev.itedit.core.timeline.Parallax? = null,
            val subjectZoom: dev.itedit.core.timeline.SubjectZoom? = null,
            /** Background canvas (N-07), main track only. */
            val canvas: dev.itedit.core.timeline.Canvas? = null,
            /** Text/watermark removal (P3-08b). */
            val erase: dev.itedit.core.timeline.Erase? = null,
            /** AI background removal (N-09). */
            val cutout: dev.itedit.core.timeline.Cutout? = null,
            /** Cinematic focus. */
            val focus: dev.itedit.core.timeline.Focus? = null,
            /** Face retouch (N-44). */
            val retouch: dev.itedit.core.timeline.Retouch? = null,
        ) : Segment {
            /** Timeline length, after speed. */
            override val durationUs: Long get() = speed.timeOf(sourceEndUs) - speed.timeOf(sourceStartUs)
        }
        data class Gap(override val durationUs: Long) : Segment
    }

    companion object {
        /**
         * Main track = first unmuted VIDEO track. Each unmuted AUDIO track becomes an audio sequence.
         * Gaps become explicit [Segment.Gap]s; trailing silence is not added.
         * Overlay, text and subtitle tracks are rendered as effects later (P1-09, Phase 2).
         */
        fun from(doc: ProjectDocument): RenderPlan {
            val tracks = doc.timeline.tracks.filter { !it.muted }
            val main = tracks.firstOrNull { it.kind == TrackKind.VIDEO }
            val all = doc.timeline.tracks
            fun lane(t: dev.itedit.core.timeline.Track) = segments(doc, t.sortedClips, Mixer.laneGain(t, all))
            val video = main?.let(::lane) ?: emptyList()
            val audio = tracks.filter { it.kind == TrackKind.AUDIO }
                .map(::lane)
                .filter { lane -> lane.any { it is Segment.Item } }
            val overlayLanes = if (video.isEmpty()) emptyList() else tracks.filter { it.kind == TrackKind.OVERLAY }
                .map(::lane)
                .filter { lane -> lane.any { it is Segment.Item } }
            val duration = (listOf(video) + audio + overlayLanes).maxOfOrNull { lane -> lane.sumOf { it.durationUs } } ?: 0L
            // With layers, every video lane runs the full length so the compositor always has a frame from each.
            fun pad(lane: List<Segment>): List<Segment> {
                val len = lane.sumOf { it.durationUs }
                return if (len < duration) lane + Segment.Gap(duration - len) else lane
            }
            val titles = Titles.layers(doc)
            // Nothing to duck under when the main lane is silenced in the mixer.
            val duck = if (main != null && Mixer.laneGain(main, all) > 0f) duckRanges(main.sortedClips, doc) else emptyList()
            if (overlayLanes.isEmpty()) return RenderPlan(video, audio, duration, titles = titles, duckRanges = duck)
            return RenderPlan(pad(video), audio, duration, overlayLanes.map(::pad), titles, duck)
        }

        /** Merged spans of main-track video clips that play sound (volume not keyed to silence). */
        fun duckRanges(clips: List<dev.itedit.core.timeline.Clip>, doc: ProjectDocument): List<LongRange> {
            val spans = clips.filter { c ->
                doc.mediaById(c.mediaId)?.kind == MediaKind.VIDEO &&
                    (c.props.volume.value > 0f || c.props.volume.keys.any { it.value > 0f })
            }.map { it.startUs until it.endUs }
            val merged = mutableListOf<LongRange>()
            for (r in spans.sortedBy { it.first }) {
                val last = merged.lastOrNull()
                if (last != null && r.first <= last.last + 1) merged[merged.size - 1] = last.first..maxOf(last.last, r.last) else merged += r
            }
            return merged
        }

        /**
         * Head (in from black) or tail (out to black) transition on one clip (N-34). The render plays half a
         * transition on each side of a cut, so the length is doubled here to play the whole style on this clip.
         */
        fun edgeTransition(t: Transition?, clip: dev.itedit.core.timeline.Clip): Transition? {
            t ?: return null
            val d = minOf(2 * t.durationUs, 2 * clip.durationUs, Transition.MAX_US)
            return if (d < Transition.MIN_US) null else t.copy(durationUs = d)
        }

        /** The transition at the cut [a] -> [b], shortened so each half fits inside its clip; null if not adjacent. */
        fun transition(a: dev.itedit.core.timeline.Clip, b: dev.itedit.core.timeline.Clip): Transition? {
            val t = a.transitionOut ?: return null
            if (a.endUs != b.startUs) return null
            val d = minOf(t.durationUs, 2 * a.durationUs, 2 * b.durationUs)
            return if (d < Transition.MIN_US) null else t.copy(durationUs = d)
        }

        private fun segments(doc: ProjectDocument, clips: List<dev.itedit.core.timeline.Clip>, laneGain: Float): List<Segment> {
            val out = mutableListOf<Segment>()
            var cursor = 0L
            for ((i, clip) in clips.withIndex()) {
                val media = doc.mediaById(clip.mediaId) ?: continue
                if (clip.startUs > cursor) out += Segment.Gap(clip.startUs - cursor)
                val prev = clips.getOrNull(i - 1)?.takeIf { doc.mediaById(it.mediaId) != null }
                val next = clips.getOrNull(i + 1)?.takeIf { doc.mediaById(it.mediaId) != null }
                out += Segment.Item(
                    media, clip.sourceStartUs, clip.sourceEndUs, clip.startUs, clip.props, clip.speed, clip.color, clip.effects,
                    transitionIn = prev?.takeIf { it.endUs == clip.startUs }?.let { transition(it, clip) }
                        ?: edgeTransition(clip.transitionHead.takeIf { prev?.endUs != clip.startUs }, clip),
                    transitionOut = if (next != null && next.startUs == clip.endUs) transition(clip, next)
                    else edgeTransition(clip.transitionOut, clip),
                    chromaKey = clip.chromaKey,
                    audioFx = clip.audio,
                    mask = clip.mask,
                    extraMasks = if (clip.mask != null) clip.extraMasks else emptyList(),
                    erase = clip.erase,
                    cutout = clip.cutout,
                    focus = clip.focus,
                    retouch = clip.retouch,
                    laneGain = laneGain,
                    blend = clip.blend,
                    kenBurns = clip.kenBurns,
                    parallax = clip.parallax,
                    subjectZoom = clip.subjectZoom,
                    canvas = clip.canvas,
                )
                cursor = clip.endUs
            }
            return out
        }
    }
}
