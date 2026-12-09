package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import dev.itedit.core.project.Proxies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Makes a light preview copy of one heavy source (P2-06): short side [Proxies.SHORT_SIDE], H.264, SDR, at most
 * 30 fps for high-frame-rate sources. Same duration and timing as the source, so clip trims map one to one.
 * Writes to a temporary file first and renames it, so a half-written proxy is never picked up.
 */
@OptIn(UnstableApi::class)
class ProxyGenerator(context: Context) {

    private val context = context.applicationContext

    suspend fun generate(source: Uri, output: File, highFrameRate: Boolean, onProgress: (Int) -> Unit = {}) =
        withContext(Dispatchers.Main) {
            coroutineScope {
                val temp = File(output.parentFile, output.name + ".part")
                temp.parentFile?.mkdirs()
                temp.delete()
                val effects = Effects(
                    emptyList(),
                    listOfNotNull(
                        FrameDropEffect.createDefaultFrameDropEffect(30f).takeIf { highFrameRate },
                        Presentation.createForShortSide(Proxies.SHORT_SIDE),
                    ),
                )
                val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).setEffects(effects).build()
                val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                    .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                    .build()
                val done = CompletableDeferred<Unit>()
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            done.complete(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            done.completeExceptionally(exportException)
                        }
                    })
                    .build()
                transformer.start(composition, temp.absolutePath)
                val watchdog = launch {
                    val holder = ProgressHolder()
                    var last = -1
                    var lastChange = SystemClock.elapsedRealtime()
                    while (true) {
                        delay(POLL_MS)
                        val now = SystemClock.elapsedRealtime()
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE && holder.progress != last) {
                            last = holder.progress
                            lastChange = now
                            onProgress(last)
                        } else if (now - lastChange > STALL_MS) {
                            done.completeExceptionally(Exporter.StalledException())
                            return@launch
                        }
                    }
                }
                try {
                    done.await()
                    if (!temp.renameTo(output)) error("Could not save the preview copy")
                } catch (e: Throwable) {
                    transformer.cancel()
                    temp.delete()
                    throw e
                } finally {
                    watchdog.cancel()
                }
            }
        }

    private companion object {
        const val POLL_MS = 500L
        const val STALL_MS = 60_000L
    }
}
