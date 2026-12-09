package dev.itedit.core.media

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.RenderPlan.Segment

/**
 * Maps a [RenderPlan] to a Media3 [Composition]. The same mapping feeds preview (CompositionPlayer)
 * and export (Transformer), so preview matches the render.
 */
@OptIn(UnstableApi::class)
object CompositionFactory {

    /** Image stills are fed to the video graph at this rate. */
    private const val IMAGE_FRAME_RATE = 30

    /**
     * @param maxAudioLanes CompositionPlayer currently previews one video + one audio sequence; export passes
     *   Int.MAX_VALUE to mix every audio lane.
     * @param effects composition-wide effects, e.g. the export's output size and frame rate.
     */
    fun build(
        plan: RenderPlan,
        maxAudioLanes: Int,
        resolveUri: (String) -> Uri = Uri::parse,
        effects: Effects = Effects.EMPTY,
    ): Composition? {
        val sequences = mutableListOf<EditedMediaItemSequence>()
        if (plan.video.any { it is Segment.Item }) {
            sequences += sequence(plan.video, setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), resolveUri)
        }
        plan.audio.take(maxAudioLanes).forEach { lane ->
            sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO), resolveUri)
        }
        if (sequences.isEmpty()) return null
        return Composition.Builder(sequences)
            .setEffects(effects)
            // SDR output everywhere: HDR sources are tone-mapped so every encoder can take the frames.
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun sequence(segments: List<Segment>, trackTypes: Set<Int>, resolveUri: (String) -> Uri): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(trackTypes)
        for (segment in segments) {
            when (segment) {
                is Segment.Gap -> builder.addGap(segment.durationUs)
                is Segment.Item -> builder.addItem(item(segment, resolveUri))
            }
        }
        return builder.build()
    }

    private fun item(segment: Segment.Item, resolveUri: (String) -> Uri): EditedMediaItem {
        val ref = segment.media
        val uri = resolveUri(ref.bundledPath ?: ref.originalUri)
        return if (ref.kind == MediaKind.IMAGE) {
            val mediaItem = MediaItem.Builder()
                .setUri(uri)
                .setImageDurationMs(segment.durationUs / 1_000)
                .build()
            EditedMediaItem.Builder(mediaItem).setFrameRate(IMAGE_FRAME_RATE).build()
        } else {
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionUs(segment.sourceStartUs)
                .setEndPositionUs(segment.sourceEndUs)
                .build()
            val mediaItem = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
            // Media3 needs the full (unclipped) source duration for audio/video items.
            EditedMediaItem.Builder(mediaItem).setDurationUs(ref.durationUs).build()
        }
    }
}
