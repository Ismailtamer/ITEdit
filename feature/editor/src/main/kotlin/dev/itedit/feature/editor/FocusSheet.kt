package dev.itedit.feature.editor

import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.media.FocusDepths
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.FocusMath
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cinematic focus: the depth model (on the phone, free) blurs the background like a real lens. Tap the picture to choose what
 * stays sharp; at another moment tap something else and press "Pull focus here" to glide the focus over. The player and
 * export use the same depth file and maths as the preview here. The action buttons stay pinned at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FocusSheet(vm: EditorViewModel, clip: Clip, media: MediaRef, sourceUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val busy by vm.focusBusy.collectAsState()
    val model by vm.photoMotion.model.collectAsStateWithLifecycle()
    val focus = clip.focus
    var strength by remember(focus?.depthId) { mutableFloatStateOf(focus?.strength ?: 0.6f) }
    var range by remember(focus?.depthId) { mutableFloatStateOf(focus?.range ?: 0.12f) }
    var picked by remember(focus?.depthId) { mutableFloatStateOf(focus?.let { FocusMath.depthAt(it, sourceUs) } ?: 0.7f) }
    var tap by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val track = remember(focus?.depthId, busy) { focus?.let { FocusDepths.load(context, it.depthId) } }
    val live = focus?.copy(strength = strength, range = range, depth = picked)
    val preview by produceState<ImageBitmap?>(null, live, sourceUs, track) {
        value = withContext(Dispatchers.Default) {
            val f = live ?: return@withContext null
            val t = track ?: return@withContext null
            val still = FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 360) ?: return@withContext null
            blurPreview(still, t, sourceUs, f, FocusMath.depthAt(f, sourceUs).let { if (f.keys.isEmpty()) picked else it }).asImageBitmap()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cinematic focus", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy != null -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.padding(4.dp))
                        Text("Reading the depth of every shot… $busy%", Modifier.padding(top = 12.dp))
                    }
                    model is PhotoMotionController.ModelState.Missing -> Text(
                        "Needs the depth model once (about ${dev.itedit.core.media.DepthEstimator.APPROX_MB} MB). After that it works offline.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    model is PhotoMotionController.ModelState.Downloading -> Text("Downloading the depth model… ${(model as PhotoMotionController.ModelState.Downloading).percent}%")
                    focus == null || track == null -> Text(
                        "Blurs the background by distance, like a real camera lens, then lets you tap to change what is sharp. " +
                            "It reads the depth of the clip once on your phone, free and offline. Longer clips take longer.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> {
                        Text("Tap the picture to choose what stays sharp.", style = MaterialTheme.typography.bodySmall)
                        Box(Modifier.fillMaxWidth()) {
                            preview?.let { img ->
                                Image(
                                    img, null,
                                    Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height).onSizeChanged { size = it }.pointerInput(track, sourceUs) {
                                        detectTapGestures { o ->
                                            if (size.width > 0) {
                                                tap = o
                                                picked = track.nearAt(sourceUs, o.x / size.width, o.y / size.height)
                                            }
                                        }
                                    },
                                    contentScale = ContentScale.Fit,
                                )
                            }
                            tap?.let { o -> Canvas(Modifier.matchParentSize()) { drawCircle(Color.White, 18.dp.toPx(), o, style = Stroke(2.dp.toPx())) } }
                        }
                        val commit = { vm.setFocus(clip.id, focus.copy(strength = strength, range = range, depth = picked)) }
                        Text("Blur amount", style = MaterialTheme.typography.labelMedium)
                        Slider(strength, { strength = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f)
                        Text("Sharp zone", style = MaterialTheme.typography.labelMedium)
                        Slider(range, { range = it }, onValueChangeFinished = { commit() }, valueRange = 0f..0.4f)
                        if (focus.keys.isNotEmpty()) Text("${focus.keys.size} focus pull point(s). Tap Set focus to clear them.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            // Pinned: always visible, whatever the state above.
            if (busy == null) {
                when {
                    model is PhotoMotionController.ModelState.Missing ->
                        Button(onClick = vm.photoMotion::downloadModel, modifier = Modifier.fillMaxWidth()) { Text("Download depth model") }
                    model is PhotoMotionController.ModelState.Ready && (focus == null || track == null) ->
                        Button(onClick = { vm.buildFocus(clip, media, picked) }, modifier = Modifier.fillMaxWidth()) { Text("Analyse and add focus") }
                    focus != null && track != null -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(onClick = { vm.setFocus(clip.id, focus.copy(strength = strength, range = range, depth = picked, keys = emptyList())) }) { Text("Set focus") }
                            OutlinedButton(onClick = {
                                val base = focus.copy(strength = strength, range = range)
                                // The first pull also pins where focus was, so it glides from there instead of jumping.
                                val seeded = if (base.keys.isEmpty()) FocusMath.withKey(base, clip.sourceStartUs, base.depth) else base
                                vm.setFocus(clip.id, FocusMath.withKey(seeded, sourceUs, picked))
                            }) { Text("Pull focus here") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.buildFocus(clip, media, picked) }) { Text("Re-analyse") }
                            TextButton(onClick = {
                                dev.itedit.core.media.FocusDepths.delete(context, focus.depthId)
                                vm.setFocus(clip.id, null); onDismiss()
                            }) { Text("Remove focus") }
                        }
                    }
                }
            }
        }
    }
}

/** A quick CPU look at the effect: one blurred copy mixed in by [FocusMath.blur] per pixel. */
private fun blurPreview(still: Bitmap, track: dev.itedit.core.media.DepthTrack, sourceUs: Long, focus: dev.itedit.core.timeline.Focus, at: Float): Bitmap {
    val w = still.width
    val h = still.height
    val small = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(still, maxOf(1, w / 10), maxOf(1, h / 10), true), w, h, true)
    val a = IntArray(w * h).also { still.getPixels(it, 0, w, 0, 0, w, h) }
    val b = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    for (y in 0 until h) for (x in 0 until w) {
        val k = FocusMath.blur(track.nearAt(sourceUs, x / (w - 1f), y / (h - 1f)), at, focus.range, 1f) * focus.strength.coerceIn(0f, 1f) * 1.4f
        val t = k.coerceIn(0f, 1f)
        val i = y * w + x
        fun ch(s: Int) = ((a[i] shr s and 255) * (1 - t) + (b[i] shr s and 255) * t).toInt()
        a[i] = (255 shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    val out = Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    still.recycle(); small.recycle()
    return out
}
