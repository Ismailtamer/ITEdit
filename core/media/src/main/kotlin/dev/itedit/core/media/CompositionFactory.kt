package dev.itedit.core.media

import android.net.Uri
import dev.itedit.core.timeline.BlendMode
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import dev.itedit.core.project.CubeLut
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.RenderPlan.Segment

/**
 * Maps a [RenderPlan] to a Media3 [Composition]. The same mapping feeds preview (CompositionPlayer)
 * and export (Transformer), so preview matches the render.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class)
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
        /** Loads a clip's LUT by id; null skips it. */
        luts: (String) -> CubeLut? = { null },
        /** Preview only (P2-06): media id to a light proxy file URI that stands in for the original. */
        proxies: Map<String, String> = emptyMap(),
        /** Keep HDR (N-41): 10-bit/HDR stays HDR; LUT-based grading is skipped (Media3 LUTs are SDR only). */
        hdr: Boolean = false,
        /** Audio-only export: strip video tracks, GL effects, compositor overlays and HDR. */
        removeVideo: Boolean = false,
    ): Composition? {
        val sequences = mutableListOf<EditedMediaItemSequence>()
        val hasVideo = plan.video.any { it is Segment.Item }
        // Layers first (Media3 draws the first input on top), main track last; see LayerCompositorSettings.
        val layersTopFirst = if (hasLayers(plan)) plan.overlays.reversed() else emptyList()
        if (removeVideo) {
            layersTopFirst.filter(::hasAudioSource).forEach { lane ->
                sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO), resolveUri, null, luts, plan.duckRanges, proxies, removeVideo = true)
            }
            if (hasAudioSource(plan.video)) {
                sequences += sequence(plan.video, setOf(C.TRACK_TYPE_AUDIO), resolveUri, null, luts, plan.duckRanges, proxies, removeVideo = true)
            }
            plan.audio.take(maxAudioLanes).filter(::hasAudioSource).forEach { lane ->
                sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO), resolveUri, null, luts, plan.duckRanges, proxies, removeVideo = true)
            }
            if (sequences.isEmpty()) return null
            return Composition.Builder(sequences)
                .setEffects(Effects.EMPTY)
                .build()
        }
        layersTopFirst.forEach { lane ->
            sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), resolveUri, outputAspect, luts, plan.duckRanges, proxies, overlay = true, hdr = hdr)
        }
        if (hasVideo) {
            sequences += sequence(plan.video, setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), resolveUri, outputAspect, luts, plan.duckRanges, proxies, hdr = hdr)
        }
        plan.audio.take(maxAudioLanes).forEach { lane ->
            sequences += sequence(lane, setOf(C.TRACK_TYPE_AUDIO), resolveUri, null, luts, plan.duckRanges, proxies)
        }
        if (sequences.isEmpty()) return null
        val builder = Composition.Builder(sequences)
        if (layersTopFirst.isNotEmpty()) builder.setVideoCompositorSettings(LayerCompositorSettings(layersTopFirst))
        return builder
            .setEffects(effects)
            // SDR output everywhere: HDR sources are tone-mapped so every encoder can take the frames.
            .setHdrMode(if (hdr) Composition.HDR_MODE_KEEP_HDR else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    /** True when [build] makes more than one video sequence, so the player needs a multi-input video graph. */
    fun hasLayers(plan: RenderPlan): Boolean = plan.overlays.isNotEmpty() && plan.video.any { it is Segment.Item }

    private fun hasAudioSource(segments: List<Segment>): Boolean =
        segments.any { it is Segment.Item && it.media.kind != MediaKind.IMAGE }

    /** [videoAspect] is null for audio-only lanes, which get no video effects. */
    private fun sequence(
        segments: List<Segment>,
        trackTypes: Set<Int>,
        resolveUri: (String) -> Uri,
        videoAspect: Float?,
        luts: (String) -> CubeLut?,
        duckRanges: List<LongRange>,
        proxies: Map<String, String>,
        overlay: Boolean = false,
        hdr: Boolean = false,
        removeVideo: Boolean = false,
    ): EditedMediaItemSequence {
        val builder = EditedMediaItemSequence.Builder(trackTypes)
        for (segment in segments) {
            when (segment) {
                is Segment.Gap -> builder.addGap(segment.durationUs)
                is Segment.Item -> if (removeVideo && segment.media.kind == MediaKind.IMAGE) {
                    builder.addGap(segment.durationUs)
                } else {
                    builder.addItem(item(segment, resolveUri, videoAspect, luts, duckRanges, proxies, overlay, hdr, removeVideo))
                }
            }
        }
        return builder.build()
    }

    private fun item(
        segment: Segment.Item,
        resolveUri: (String) -> Uri,
        videoAspect: Float?,
        luts: (String) -> CubeLut?,
        duckRanges: List<LongRange>,
        proxies: Map<String, String>,
        overlay: Boolean,
        hdr: Boolean,
        removeVideo: Boolean,
    ): EditedMediaItem {
        val ref = segment.media
        // A proxy has the same timing as its source, so clipping and speed still use source time.
        val uri = proxies[ref.id]?.let(Uri::parse) ?: resolveUri(ref.bundledPath ?: ref.originalUri)
        val effects = Effects(
            ClipEffects.audio(segment, duckRanges),
            videoAspect?.let {
                val layout = if (overlay) ClipEffects.overlayVideo(segment) else ClipEffects.video(segment, it) + TransitionEffects.video(segment, it)
                // Blend goes last so it sees the graded, effected layer (P2-05d).
                val blend = if (overlay && segment.blend != BlendMode.NORMAL) listOf(BlendEffect(segment.blend)) else emptyList()
                layout + ColorEffects.video(segment, luts, hdr) + FxEffects.video(segment.effects) + blend
            }.orEmpty(),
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
            val builder = EditedMediaItem.Builder(mediaItem)
                .setDurationUs(ref.durationUs)
                .setEffects(effects)
                .setRemoveVideo(removeVideo)
            if (!segment.speed.isNormal) builder.setSpeed(SpeedParameters(ClipSpeed(segment), segment.speed.keepPitch))
            builder.build()
        }
    }
}

/**
 * Media3 speed for one clip (P2-03). Times here are item-relative source time after clipping, so they are
 * offset by the clip's source start to reach [dev.itedit.core.timeline.Speed]'s absolute ramp steps.
 */
@OptIn(UnstableApi::class)
internal class ClipSpeed(private val item: Segment.Item) : SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = item.speed.speedAt(item.sourceStartUs + timeUs)

    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
        item.speed.nextChangeUs(item.sourceStartUs + timeUs)?.let { it - item.sourceStartUs } ?: C.TIME_UNSET
}
