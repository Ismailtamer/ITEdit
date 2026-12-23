package dev.itedit.feature.editor

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.CutoutMattes
import dev.itedit.core.media.CutoutPreview
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.ObjectSelect
import dev.itedit.core.timeline.BlendMode
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Cutout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Smart cutout and blend (N-09): tap or draw a box around what to keep (or take people automatically), and it is
 * found on the device and followed through the clip. Then it is blended into the shot: edge softness, colour match to
 * the video below, a drop shadow and a blend mode. The preview shows what stays over a checkerboard; the player and
 * export use the same matte and the same maths.
 *
 * [base] is the video the layer sits over (its media and the source time at the playhead), for the colour match.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CutoutSheet(
    vm: EditorViewModel, clip: Clip, media: MediaRef, sourceUs: Long, onOverlay: Boolean, base: Pair<MediaRef, Long>?, onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val busy by vm.cutoutBusy.collectAsState()
    val cutout = clip.cutout
    var repick by remember(cutout?.matteId) { mutableStateOf(false) }
    var softness by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.softness ?: 0.2f) }
    var grow by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.grow ?: 0f) }
    var invert by remember(cutout?.matteId) { mutableStateOf(cutout?.invert ?: false) }
    var match by remember(cutout?.matteId, cutout?.matchGain) { mutableFloatStateOf(cutout?.match ?: 0f) }
    var shadow by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.shadow ?: 0f) }
    var shadowSoft by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.shadowSoft ?: 0.5f) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cutout & blend", style = MaterialTheme.typography.titleLarge)
            val progress = busy
            if (progress != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.padding(4.dp))
                    Text("Finding it in every frame… $progress%", Modifier.padding(top = 12.dp))
                }
            } else if (cutout == null || repick) {
                Text(
                    "Tap the thing you want to keep, or drag a box around it. It is found on your phone, free and offline, and followed " +
                        "through the clip. On the main track the rest turns black; put the clip on an overlay lane to blend it into another shot.",
                    style = MaterialTheme.typography.bodySmall,
                )
                PickFrame(media, sourceUs) { prompt -> repick = false; vm.pickCutout(clip, media, sourceUs, prompt) }
                Button(onClick = { repick = false; vm.buildCutout(clip, media) }) { Text("Pick people automatically") }
            } else {
                val live = cutout.copy(softness = softness, grow = grow, invert = invert, match = match, shadow = shadow, shadowSoft = shadowSoft)
                val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, live, sourceUs) {
                    value = withContext(Dispatchers.Default) {
                        val matte = CutoutMattes.load(context, live.matteId) ?: return@withContext null
                        val still = FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 480)
                            ?: return@withContext null
                        CutoutPreview.render(still, matte, sourceUs, live).asImageBitmap()
                    }
                }
                preview?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height), contentScale = ContentScale.Fit) }
                    ?: Text("Matte not found on this device. Tap Pick again.", style = MaterialTheme.typography.bodySmall)
                val commit = { vm.setCutout(clip.id, live) }
                Text("Edge softness", style = MaterialTheme.typography.labelMedium)
                Slider(softness, { softness = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f)
                Text("Shrink  ◂  ▸  Grow", style = MaterialTheme.typography.labelMedium)
                Slider(grow, { grow = it }, onValueChangeFinished = { commit() }, valueRange = -1f..1f)
                if (onOverlay) {
                    Text("Blend into the shot", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.matchCutoutColors(clip, media, sourceUs, base!!.first, base.second) },
                            enabled = base != null,
                        ) { Text("Match colours to video below") }
                    }
                    Text("Colour match", style = MaterialTheme.typography.labelMedium)
                    Slider(match, { match = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f, enabled = cutout.matchGain != listOf(1f, 1f, 1f))
                    Text("Shadow", style = MaterialTheme.typography.labelMedium)
                    Slider(shadow, { shadow = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f)
                    if (shadow > 0f) {
                        Text("Shadow softness", style = MaterialTheme.typography.labelMedium)
                        Slider(shadowSoft, { shadowSoft = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BLEND_CHOICES.forEach { m ->
                            FilterChip(clip.blend == m, { vm.setClipBlend(clip.id, m) }, label = { Text(m.label) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(invert, { invert = !invert; vm.setCutout(clip.id, live.copy(invert = invert)) }, label = { Text("Keep background instead") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { repick = true }) { Text("Pick again") }
                    TextButton(onClick = { vm.setCutout(clip.id, null); onDismiss() }) { Text("Remove cutout") }
                }
            }
        }
    }
}

private val BLEND_CHOICES = listOf(BlendMode.NORMAL, BlendMode.SCREEN, BlendMode.MULTIPLY, BlendMode.OVERLAY, BlendMode.SOFT_LIGHT)

/** The frame at [sourceUs]: a tap picks a point, a drag draws a box; both come back as 0..1 of the frame, y down. */
@Composable
internal fun PickFrame(media: MediaRef, sourceUs: Long, onPrompt: (ObjectSelect.Prompt) -> Unit) {
    val context = LocalContext.current
    val still by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, sourceUs) {
        value = withContext(Dispatchers.Default) {
            FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 720)?.asImageBitmap()
        }
    }
    val img = still ?: return
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height).onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures { p -> onPrompt(ObjectSelect.Prompt.Tap(p.x / size.width, p.y / size.height)) }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { drag = it to it },
                    onDrag = { change, _ -> drag = drag?.copy(second = change.position) },
                    onDragEnd = {
                        drag?.let { (a, b) ->
                            if (kotlin.math.abs(a.x - b.x) > 24f && kotlin.math.abs(a.y - b.y) > 24f) {
                                onPrompt(ObjectSelect.Prompt.Box(a.x / size.width, a.y / size.height, b.x / size.width, b.y / size.height))
                            } else {
                                // A short or thin drag is a tap where it started.
                                onPrompt(ObjectSelect.Prompt.Tap(a.x / size.width, a.y / size.height))
                            }
                        }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                )
            },
    ) {
        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        drag?.let { (a, b) ->
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.White, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)), style = Stroke(3f))
            }
        }
    }
}
