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
        /** Output width / height; clip fit, fill and transforms are laid out in this frame. */
        outputAspect: Float = 16f / 9f,
    ): Composition? {
        val sequences = mutableListOf<EditedMediaItemSequence>()
        if (plan.video.any { it is Segment.Item }) {
            sequences += sequence(plan.video, setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), resolveUri, outputAspect)
        }
        plan.audio.take(maxAudioLanes).forEach { lane ->
            sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO), resolveUri, null)
        }
        if (sequences.isEmpty()) return null
        return Composition.Builder(sequences)
            .setEffects(effects)
            // SDR output everywhere: HDR sources are tone-mapped so every encoder can take the frames.
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    /** [videoAspect] is null for audio-only lanes, which get no video effects. */
    private fun sequence(
        segments: List<Segment>,
        trackTypes: Set<Int>,
        resolveUri: (String) -> Uri,
        videoAspect: Float?,
    ): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(trackTypes)
        for (segment in segments) {
            when (segment) {
                is Segment.Gap -> builder.addGap(segment.durationUs)
                is Segment.Item -> builder.addItem(item(segment, resolveUri, videoAspect))
            }
        }
        return builder.build()
    }

    private fun item(segment: Segment.Item, resolveUri: (String) -> Uri, videoAspect: Float?): EditedMediaItem {
        val ref = segment.media
        val uri = resolveUri(ref.bundledPath ?: ref.originalUri)
        val effects = Effects(
            ClipEffects.audio(segment),
            videoAspect?.let { ClipEffects.video(segment, it) }.orEmpty(),
        )
        return if (ref.kind == MediaKind.IMAGE) {
            val mediaItem = MediaItem.Builder()
                .setUri(uri)
                .setImageDurationMs(segment.durationUs / 1_000)
                .build()
            EditedMediaItem.Builder(mediaItem).setFrameRate(IMAGE_FRAME_RATE).setEffects(effects).build()
        } else {
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionUs(segment.sourceStartUs)
                .setEndPositionUs(segment.sourceEndUs)
                .build()
            val mediaItem = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
            // Media3 needs the full (unclipped) source duration for audio/video items.
            EditedMediaItem.Builder(mediaItem).setDurationUs(ref.durationUs).setEffects(effects).build()
        }
    }
}
