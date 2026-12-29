package dev.itedit.core.media

import android.graphics.Matrix
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import dev.itedit.core.project.AudioMath
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Fit
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Per-clip Media3 effects built from [ClipProps] (P2-02). Shared by preview and export.
 *
 * Frame times reaching item effects are composition time (Transformer adds each item's sequence offset; the
 * preview sink does the same), which on the main track equals timeline time, so [SourceClock] maps them back
 * to the clip's source time where keyframes live. Item-relative times are accepted as a fallback.
 */
@OptIn(UnstableApi::class)
internal object ClipEffects {

    fun video(item: Segment.Item, outputAspect: Float): List<Effect> {
        val props = item.props
        val clock = SourceClock(item)
        val layout = if (props.fit == Fit.FILL) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        val out = mutableListOf<Effect>()
        // First, so the areas line up with the source frame they were drawn on.
        item.erase?.let { out += EraseEffect(it, item) }
        item.retouch?.let { out += RetouchEffect(it) }
        item.cutout?.let { out += CutoutEffect(it, item, toBlack = true) }
        item.focus?.let { out += FocusEffect(it, item) }
        // Photo motion moves the whole picture inside its own frame, before crop, mask and letterboxing (P3-07).
        out += PhotoMotionEffects.video(item)
        crop(props.crop)?.let { out += it }
        out += masks(item, toBlack = true)
        val canvas = item.canvas
        if (canvas != null) {
            // Canvas (N-07) does the resize, fit and transform itself so it can paint around the moved picture.
            out += CanvasEffect(canvas, item, outputAspect, props.fit == Fit.FILL) { sourceUs -> transform(props, sourceUs, outputAspect) }
        } else {
            out += Presentation.createForAspectRatio(outputAspect, layout)
        }
        if (canvas == null && (props.x.isAnimated || props.y.isAnimated || props.scale.isAnimated || props.rotation.isAnimated ||
            props.x.value != 0f || props.y.value != 0f || props.scale.value != 1f || props.rotation.value != 0f)
        ) {
            out += MatrixTransformation { t -> transform(props, clock.sourceUs(t), outputAspect) }
        }
        if (props.opacity.isAnimated || props.opacity.value != 1f) {
            // On the main track there is nothing underneath, so opacity fades to black (overlays get real alpha in P2-05).
            out += RgbMatrix { t, _ -> scaleRgb(props.opacity.at(clock.sourceUs(t))) }
        }
        return out
    }

    /**
     * Effects for a picture-in-picture layer: crop only. Position, scale, rotation and opacity are applied by
     * the compositor ([LayerCompositorSettings]), and no letterboxing, so the layer keeps its own shape.
     */
    fun overlayVideo(item: Segment.Item): List<Effect> =
        listOfNotNull(item.erase?.let { EraseEffect(it, item) }, item.retouch?.let(::RetouchEffect), item.cutout?.let { CutoutEffect(it, item, toBlack = false) }, item.focus?.let { FocusEffect(it, item) }) + PhotoMotionEffects.video(item) +
            listOfNotNull(crop(item.props.crop), item.chromaKey?.let(::ChromaKeyEffect)) + masks(item, toBlack = false)

    /** One pass per mask (N-30); only the last one turns coverage into black on the main track. */
    private fun masks(item: Segment.Item, toBlack: Boolean): List<Effect> {
        val first = item.mask ?: return emptyList()
        val all = listOf(first) + item.extraMasks
        return all.mapIndexed { i, m -> MaskEffect(m, toBlack && i == all.lastIndex, item, op = if (i == 0) null else m.op) }
    }

    /** Media3 crop in NDC; null when nothing is cut. */
    private fun crop(c: dev.itedit.core.timeline.Crop): Effect? =
        if (c.isNone) null else Crop(-1f + 2f * c.left, 1f - 2f * c.right, -1f + 2f * c.bottom, 1f - 2f * c.top)

    /** Volume keys, fades, EQ and ducking in one pass; nothing when the clip's audio is untouched. */
    fun audio(item: Segment.Item, duckRanges: List<LongRange>): List<AudioProcessor> {
        val v = item.props.volume
        val fx = item.audioFx
        val ducks = fx.duck && duckRanges.isNotEmpty()
        val neutral = !v.isAnimated && v.value == 1f && fx.fadeInUs == 0L && fx.fadeOutUs == 0L && !fx.hasEq && !fx.cleanVoice && !ducks && item.laneGain == 1f &&
            fx.pan == 0f && !fx.compress
        return if (neutral) emptyList() else listOf(ClipAudioProcessor(item, if (ducks) duckRanges else emptyList()))
    }

    /** Scale, then rotate about the center (aspect-corrected so it doesn't skew), then move. NDC, y up. */
    private fun transform(props: ClipProps, sourceUs: Long, aspect: Float): Matrix = Matrix().apply {
        val s = props.scale.at(sourceUs)
        postScale(s, s)
        postScale(aspect, 1f)
        postRotate(-props.rotation.at(sourceUs))
        postScale(1f / aspect, 1f)
        postTranslate(props.x.at(sourceUs), -props.y.at(sourceUs))
    }

    private fun scaleRgb(o: Float): FloatArray {
        val k = o.coerceIn(0f, 1f)
        return floatArrayOf(
            k, 0f, 0f, 0f,
            0f, k, 0f, 0f,
            0f, 0f, k, 0f,
            0f, 0f, 0f, 1f,
        )
    }
}

/** Maps a frame/sample time (timeline time, after speed) to the clip's source time. */
internal class SourceClock(private val item: Segment.Item) {
    private val duration = item.durationUs

    fun sourceUs(timeUs: Long): Long =
        item.speed.sourceAfter(item.sourceStartUs, localUs(timeUs)).coerceIn(item.sourceStartUs, item.sourceEndUs)

    /** Time since the clip's start on the timeline, in 0..duration. */
    fun localUs(timeUs: Long): Long {
        val inTimeline = timeUs >= item.timelineStartUs - SLACK_US && timeUs <= item.timelineStartUs + duration + SLACK_US
        return (if (inTimeline) timeUs - item.timelineStartUs else timeUs).coerceIn(0, duration)
    }

    private companion object {
        const val SLACK_US = 50_000L
    }
}

/**
 * Clip audio (P2-01, P2-07) on 16-bit or float PCM: keyframed volume x fades x ducking, then the 3-band EQ.
 * Position = stream offset after each flush + frames since, mapped through [SourceClock] like the video effects.
 */
@OptIn(UnstableApi::class)
internal class ClipAudioProcessor(private val item: Segment.Item, private val duckRanges: List<LongRange>) : BaseAudioProcessor() {
    private val volume = item.props.volume
    private val fx = item.audioFx
    private val clock = SourceClock(item)
    private var positionUs = 0L
    private var frames = 0L
    /** One EQ chain per channel. */
    private var eq: List<List<AudioMath.Biquad>> = emptyList()
    /** Clean voice (P2-19): per channel, an 80 Hz high-pass then a soft noise gate. */
    private var rumble: List<AudioMath.Biquad> = emptyList()
    private var gates: List<AudioMath.NoiseGate> = emptyList()
    private var compressors: List<AudioMath.Compressor> = emptyList()
    private var panL = 1f
    private var panR = 1f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        eq = if (fx.hasEq) {
            List(inputAudioFormat.channelCount) {
                AudioMath.eqBands(fx.lowDb, fx.midDb, fx.highDb, inputAudioFormat.sampleRate.toDouble())
            }
        } else {
            emptyList()
        }
        val fs = inputAudioFormat.sampleRate.toDouble()
        rumble = if (fx.cleanVoice) List(inputAudioFormat.channelCount) { AudioMath.Biquad.highPass(80.0, fs) } else emptyList()
        gates = if (fx.cleanVoice) List(inputAudioFormat.channelCount) { AudioMath.NoiseGate(fs) } else emptyList()
        compressors = if (fx.compress) List(inputAudioFormat.channelCount) { AudioMath.Compressor(fs) } else emptyList()
        val (l, r) = if (inputAudioFormat.channelCount == 2) AudioMath.panGains(fx.pan) else 1f to 1f
        panL = l
        panR = r
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        positionUs = streamMetadata.positionOffsetUs
        frames = 0
        eq.forEach { chain -> chain.forEach { it.reset() } }
        rumble.forEach { it.reset() }
        gates.forEach { it.reset() }
        compressors.forEach { it.reset() }
    }

    private fun gainAt(t: Long): Float {
        val local = clock.localUs(t)
        var g = item.laneGain * volume.at(clock.sourceUs(t)) * AudioMath.fadeGain(local, item.durationUs, fx.fadeInUs, fx.fadeOutUs)
        if (duckRanges.isNotEmpty()) g *= AudioMath.duckGain(item.timelineStartUs + local, duckRanges)
        return g
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val format = inputAudioFormat
        val bytesPerFrame = format.bytesPerFrame
        val count = inputBuffer.remaining() / bytesPerFrame
        val out = replaceOutputBuffer(count * bytesPerFrame)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val float = format.encoding == C.ENCODING_PCM_FLOAT
        // Gain changes slowly: evaluate it every 64 frames.
        var gain = 1f
        for (f in 0 until count) {
            if (f % 64 == 0) gain = gainAt(positionUs + (frames + f) * 1_000_000L / format.sampleRate)
            for (ch in 0 until format.channelCount) {
                var x = if (float) input.getFloat().toDouble() else input.getShort() / 32768.0
                // Clean voice works on the source level, so faders, fades and ducking don't move the gate threshold.
                if (rumble.isNotEmpty()) x = gates[ch].process(rumble[ch].process(x))
                if (compressors.isNotEmpty()) x = compressors[ch].process(x)
                x *= gain
                if (eq.isNotEmpty()) eq[ch].forEach { x = it.process(x) }
                if (ch == 0) x *= panL else if (ch == 1) x *= panR
                if (float) {
                    out.putFloat(x.toFloat())
                } else {
                    out.putShort((x * 32768.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            }
        }
        frames += count
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onReset() {
        eq = emptyList()
        rumble = emptyList()
        gates = emptyList()
        compressors = emptyList()
        panL = 1f
        panR = 1f
    }
}
