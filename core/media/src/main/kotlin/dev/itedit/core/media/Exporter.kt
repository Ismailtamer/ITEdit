package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.media.MediaCodecInfo
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.RenderPlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Renders a [RenderPlan] to an MP4 file with Media3 [Transformer]. Every audio lane is mixed.
 *
 * Anti-freeze: a watchdog cancels the export when progress stops moving, then retries once at the next lower
 * resolution ([ExportSettings.fallback]). Transformer must run on a Looper thread, so this hops to Main.
 */
@OptIn(UnstableApi::class)
class Exporter(context: Context, private val resolveUri: (String) -> Uri = Uri::parse) {

    private val context = context.applicationContext

    class StalledException : IllegalStateException("Export stopped making progress")

    /** @return the settings actually used (the fallback if the first attempt stalled). */
    suspend fun export(
        plan: RenderPlan,
        settings: ExportSettings,
        output: File,
        captions: BurnInCaptions? = null,
        /** Typefaces for title font keys (P2-09); missing keys use the default bold font. */
        titleFonts: Map<String, Typeface> = emptyMap(),
        /** Pictures for logo layers' brand-kit keys (P3-08a). */
        titleLogos: Map<String, Bitmap> = emptyMap(),
        /** Pictures and animation frames for catalog sticker layers (P3-06e). */
        titleStickers: StickerFrames? = null,
        /** Skip video tracks, GL effects, overlays and HDR for audio-only exports. */
        removeVideo: Boolean = false,
        onProgress: (Int) -> Unit,
    ): ExportSettings = withContext(Dispatchers.Main) {
        try {
            runOnce(plan, settings, output, captions, titleFonts, titleLogos, titleStickers, removeVideo, onProgress)
            settings
        } catch (e: ExportException) {
            // Keep HDR (N-41) needs a 10-bit HEVC encoder and HDR-capable effects; when the phone can't, export SDR.
            if (removeVideo || !settings.hdr) throw e
            val sdr = settings.copy(hdr = false)
            onProgress(0)
            runOnce(plan, sdr, output, captions, titleFonts, titleLogos, titleStickers, false, onProgress)
            sdr
        } catch (e: StalledException) {
            val lower = if (removeVideo) null else settings.fallback()
            if (lower == null) throw e
            onProgress(0)
            runOnce(plan, lower, output, captions, titleFonts, titleLogos, titleStickers, false, onProgress)
            lower
        }
    }

    private suspend fun runOnce(
        plan: RenderPlan,
        settings: ExportSettings,
        output: File,
        captions: BurnInCaptions?,
        titleFonts: Map<String, Typeface>,
        titleLogos: Map<String, Bitmap>,
        titleStickers: StickerFrames?,
        removeVideo: Boolean,
        onProgress: (Int) -> Unit,
    ) =
        coroutineScope {
            val (width, height) = settings.size
            val effects = if (removeVideo) {
                Effects.EMPTY
            } else {
                Effects(
                    /* audioProcessors = */ emptyList(),
                    /* videoEffects = */ listOfNotNull(
                        FrameDropEffect.createDefaultFrameDropEffect(settings.fps.toFloat()),
                        Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT),
                        // Right after Presentation, so the sharpening works on the frame as scaled to the output size.
                        FxShader(ClipEffect(EffectKind.SHARPEN, 0.5f)).takeIf { settings.sharpen },
                        // After Presentation, so captions are drawn at output resolution in timeline time.
                        plan.titles.takeIf { it.isNotEmpty() }?.let { TitleOverlay.effect(it, titleFonts, titleLogos, titleStickers, width, height) },
                        captions?.takeIf { it.hasAnyCues }?.let { CaptionOverlay.effect(it, width, height) },
                    ),
                )
            }
            val composition = CompositionFactory.build(
                plan = plan,
                maxAudioLanes = Int.MAX_VALUE,
                resolveUri = resolveUri,
                effects = effects,
                outputAspect = width.toFloat() / height,
                luts = LutLibrary(context)::load,
                hdr = !removeVideo && settings.hdr,
                removeVideo = removeVideo,
            ) ?: throw IllegalStateException("Nothing to export")

            output.parentFile?.mkdirs()
            output.delete()
            val done = CompletableDeferred<Unit>()
            val transformerBuilder = Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        done.complete(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        done.completeExceptionally(exportException)
                    }
                })
            if (!removeVideo) {
                transformerBuilder
                    .setVideoMimeType(if (settings.hdr) MimeTypes.VIDEO_H265 else settings.codec.mimeType)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(
                                VideoEncoderSettings.Builder().setBitrate(settings.bitrateBps).apply {
                                    if (settings.social) {
                                        // Clear Social Export: VBR spends bits where the picture needs them; High profile.
                                        setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                                        setEncodingProfileLevel(MediaCodecInfo.CodecProfileLevel.AVCProfileHigh, MediaCodecInfo.CodecProfileLevel.AVCLevel4)
                                    }
                                }.build(),
                            )
                            .build(),
                    )
            }
            val transformer = transformerBuilder.build()
            transformer.start(composition, output.absolutePath)

            val watchdog = launch {
                val holder = ProgressHolder()
                var last = -1
                var lastChange = SystemClock.elapsedRealtime()
                while (true) {
                    delay(POLL_MS)
                    val now = SystemClock.elapsedRealtime()
                    val available = transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE
                    if (available && holder.progress != last) {
                        last = holder.progress
                        lastChange = now
                        onProgress(last)
                    } else if (now - lastChange > if (last < 0) STARTUP_STALL_MS else STALL_MS) {
                        done.completeExceptionally(StalledException())
                        return@launch
                    }
                }
            }
            try {
                done.await()
            } catch (e: Throwable) {
                // Covers errors, stalls and coroutine cancellation (user cancel): stop the encoder, drop the file.
                transformer.cancel()
                output.delete()
                throw e
            } finally {
                watchdog.cancel()
            }
            onProgress(100)
        }

    private companion object {
        const val POLL_MS = 250L
        const val STALL_MS = 20_000L
        const val STARTUP_STALL_MS = 60_000L
    }
}
