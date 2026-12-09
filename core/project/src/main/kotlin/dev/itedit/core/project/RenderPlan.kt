package dev.itedit.core.project

import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.TrackKind

/**
 * Engine-neutral description of what to play or render, derived from a [ProjectDocument].
 * `core:media` turns it into a Media3 `Composition`; keeping the mapping here makes it unit-testable.
 */
data class RenderPlan(
    val video: List<Segment>,
    val audio: List<List<Segment>>,
    val durationUs: Long,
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
            val video = main?.let { segments(doc, it.sortedClips) } ?: emptyList()
            val audio = tracks.filter { it.kind == TrackKind.AUDIO }
                .map { segments(doc, it.sortedClips) }
                .filter { lane -> lane.any { it is Segment.Item } }
            val duration = (listOf(video) + audio).maxOfOrNull { lane -> lane.sumOf { it.durationUs } } ?: 0L
            return RenderPlan(video, audio, duration)
        }

        private fun segments(doc: ProjectDocument, clips: List<dev.itedit.core.timeline.Clip>): List<Segment> {
            val out = mutableListOf<Segment>()
            var cursor = 0L
            for (clip in clips) {
                val media = doc.mediaById(clip.mediaId) ?: continue
                if (clip.startUs > cursor) out += Segment.Gap(clip.startUs - cursor)
                out += Segment.Item(media, clip.sourceStartUs, clip.sourceEndUs, clip.startUs, clip.props, clip.speed, clip.color)
                cursor = clip.endUs
            }
            return out
        }
    }
}
