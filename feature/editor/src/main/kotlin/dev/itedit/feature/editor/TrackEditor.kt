package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.Erasing
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.Titles
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.LumaFrame
import dev.itedit.core.timeline.PatchTracker
import dev.itedit.core.timeline.TrackSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Object tracking (N-10): pick the moving subject on the video under [layer] (a text, sticker or overlay), then
 * "Track" follows it on-device from the playhead to the end of the layer and writes ordinary X/Y keyframes, so
 * the result stays editable. Place the layer on the subject first: it keeps that offset.
 */
@Composable
internal fun TrackEditor(vm: EditorViewModel, layer: Clip, base: Clip, media: MediaRef, playheadUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourceUs = base.sourceAt(playheadUs)
    val frame by produceState<Bitmap?>(null, media.id, sourceUs) {
        value = withContext(Dispatchers.IO) { FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 1280) }
    }
    var cx by remember { mutableFloatStateOf(0.5f) }
    var cy by remember { mutableFloatStateOf(0.5f) }
    var boxSize by remember { mutableFloatStateOf(0.12f) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    Dialog(onDismissRequest = { job?.cancel(); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Track a subject", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text("Tap the thing the layer should follow.", style = MaterialTheme.typography.bodySmall, color = Color.White)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bmp = frame
                if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    val aspect = bmp.width.toFloat() / bmp.height
                    Box(Modifier.aspectRatio(aspect)) {
                        Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(progress == null) {
                                if (progress == null) detectTapGestures { p -> cx = (p.x / this.size.width).coerceIn(0f, 1f); cy = (p.y / this.size.height).coerceIn(0f, 1f) }
                            },
                        ) {
                            val w = boxSize * this.size.width
                            val h = w
                            drawRect(Color(0xFFFFC107), Offset(cx * this.size.width - w / 2, cy * this.size.height - h / 2), Size(w, h), style = Stroke(3.dp.toPx()))
                        }
                    }
                }
            }
            val p = progress
            if (p != null) {
                LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth())
                Text("Tracking ${(p * 100).toInt()}%", color = Color.White, style = MaterialTheme.typography.labelMedium)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Box size", Modifier.width(96.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(boxSize, { boxSize = it }, valueRange = 0.05f..0.3f, modifier = Modifier.weight(1f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { job?.cancel(); onDismiss() }) { Text("Cancel") }
                Box(Modifier.weight(1f))
                Button(
                    enabled = frame != null && progress == null,
                    onClick = {
                        progress = 0f
                        job = scope.launch {
                            val samples = runCatching {
                                withContext(Dispatchers.Default) { trackSubject(context, layer, base, media, playheadUs, cx, cy, boxSize) { progress = it } }
                            }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }
                            if (samples.size < 2) {
                                vm.say("Couldn't follow that. Pick a clearer, high-contrast spot and try again.")
                                progress = null
                            } else {
                                vm.edit { Edits.pinToTrack(it, layer.id, samples, yDown = Titles.isTitle(layer)) }
                                vm.say(if (samples.last().timelineUs < minOf(layer.endUs, base.endUs) - 200_000) "Tracked until the subject was lost. Edit the keyframes if needed." else "Tracked. Edit the keyframes if needed.")
                                onDismiss()
                            }
                        }
                    },
                ) { Text("Track") }
            }
        }
    }
}

/** Frame step while tracking, in microseconds (12 per second); keyframes are thinned afterwards. */
private const val STEP_US = 83_333L
private const val MAX_STEPS = 720
private const val LOST_IN_A_ROW = 4

/**
 * Follows the patch at ([cx], [cy]) (0..1, y down) of [base] from [startUs] to the end of [layer] or [base],
 * whichever is first. Stops early when the subject is lost for a few frames. Call off the main thread.
 */
private suspend fun trackSubject(
    context: Context, layer: Clip, base: Clip, media: MediaRef, startUs: Long,
    cx: Float, cy: Float, size: Float, onProgress: (Float) -> Unit,
): List<TrackSample> {
    val uri = Uri.parse(media.bundledPath ?: media.originalUri)
    val endUs = minOf(layer.endUs, base.endUs)
    fun luma(t: Long): LumaFrame? {
        val bmp = FrameGrabber.still(context, media, uri, base.sourceAt(t), 320) ?: return null
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        return LumaFrame(bmp.width, bmp.height, Erasing.luma(px)).also { bmp.recycle() }
    }
    val first = luma(startUs) ?: return emptyList()
    val half = (size * first.w / 2).toInt().coerceIn(6, 28)
    val tracker = PatchTracker(first, cx * first.w, cy * first.h, half, search = (half * 2).coerceIn(24, 40))
    val out = mutableListOf(TrackSample(startUs, tracker.start.x / first.w, tracker.start.y / first.h))
    var lost = 0
    var t = startUs + STEP_US
    var n = 0
    while (t <= endUs && n++ < MAX_STEPS) {
        coroutineContext.ensureActive()
        val f = luma(t)?.takeIf { it.w == first.w && it.h == first.h } ?: break
        val s = tracker.next(f)
        if (s.lost) { if (++lost >= LOST_IN_A_ROW) break } else { lost = 0 }
        if (!s.lost) out += TrackSample(t, s.x / first.w, s.y / first.h)
        onProgress(((t - startUs).toFloat() / (endUs - startUs).coerceAtLeast(1)).coerceIn(0f, 1f))
        t += STEP_US
    }
    return out
}
