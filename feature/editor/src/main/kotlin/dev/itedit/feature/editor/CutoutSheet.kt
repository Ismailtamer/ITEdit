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
import kotlinx.coroutines.launch
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.ai.SubjectFinderAi
import androidx.compose.foundation.layout.size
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
    var edgeTam by remember { mutableStateOf(false) }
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
                    "Draw a line around the thing you want to keep, tap it, or let the AI find it. It is found on your phone, free and offline, and followed " +
                        "through the clip. On the main track the rest turns black; put the clip on an overlay lane to blend it into another shot.",
                    style = MaterialTheme.typography.bodySmall,
                )
                PickFrame(media, sourceUs) { prompt, sens -> repick = false; vm.pickCutout(clip, media, sourceUs, prompt, sens, edgeTam) }
                Button(onClick = { repick = false; vm.buildCutout(clip, media) }) { Text("Pick people automatically") }
                val soft by vm.modnet.state.collectAsState()
                when (val m = soft) {
                    EdgeTamController.State.Missing -> {
                        Text(
                            "For soft hair and clean edges on people, download the MODNet model once (about ${dev.itedit.core.media.Modnet.APPROX_MB} MB). After that it works offline.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = vm.modnet::download) { Text("Download MODNet model") }
                    }
                    is EdgeTamController.State.Downloading -> ProgressLine("Downloading MODNet model", m.percent.takeIf { it >= 0 })
                    EdgeTamController.State.Ready -> Button(onClick = { repick = false; vm.buildCutout(clip, media, soft = true) }) { Text("Pick people with soft edges (MODNet)") }
                }
                val tam by vm.edgeTam.state.collectAsState()
                when (val m = tam) {
                    EdgeTamController.State.Missing -> {
                        Text(
                            "For a sharper pick of any object (not only people), download the EdgeTAM model once (about ${dev.itedit.core.media.EdgeTam.APPROX_MB} MB). After that it works offline.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = vm.edgeTam::download) { Text("Download EdgeTAM model") }
                    }
                    is EdgeTamController.State.Downloading -> ProgressLine("Downloading EdgeTAM model", m.percent.takeIf { it >= 0 })
                    EdgeTamController.State.Ready -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.Switch(edgeTam, { edgeTam = it })
                        Text("Sharper pick with EdgeTAM (any object, slower). Off keeps the usual pick.", style = MaterialTheme.typography.bodySmall)
                    }
                }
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

/** A thing the AI found in the picture, with its outline from the on-device selector (grid indices, [SIDE] wide). */
private class Found(val label: String, val box: ObjectSelect.Prompt.Box, val mask: FloatArray, val outline: IntArray, val color: Color)

private const val SIDE = 256
private val FOUND_COLORS = listOf(Color(0xFFFFD60A), Color(0xFF30D5C8), Color(0xFFFF6B6B), Color(0xFF7CFC00), Color(0xFFB388FF), Color(0xFFFFA726))

/**
 * The frame at [sourceUs]. Draw a line around the thing, tap it, or tap one of the outlined things the AI found
 * ("Find with AI", needs a Gemini key from AI tools). Everything comes back as 0..1 of the frame, y down, plus the
 * sensitivity (0..1) of the slider: higher grabs more of soft edges and shadows, lower keeps to the clear core.
 */
@Composable
internal fun PickFrame(media: MediaRef, sourceUs: Long, onPrompt: (ObjectSelect.Prompt, Float) -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val bitmap by produceState<android.graphics.Bitmap?>(null, sourceUs) {
        value = withContext(Dispatchers.Default) {
            FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 720)
        }
    }
    val bmp = bitmap ?: return
    val img = remember(bmp) { bmp.asImageBitmap() }
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    var line by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var sensitivity by remember { mutableFloatStateOf(0.5f) }
    var found by remember(bmp) { mutableStateOf<List<Found>>(emptyList()) }
    var finding by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val send = { p: ObjectSelect.Prompt -> onPrompt(p, sensitivity) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height).onSizeChanged { size = it }
                .pointerInput(found) {
                    detectTapGestures { p ->
                        val fx = p.x / size.width
                        val fy = p.y / size.height
                        val hit = found.lastOrNull { it.mask[(fy * SIDE).toInt().coerceIn(0, SIDE - 1) * SIDE + (fx * SIDE).toInt().coerceIn(0, SIDE - 1)] > 0.5f }
                        send(hit?.box ?: ObjectSelect.Prompt.Tap(fx, fy))
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { line = listOf(it) },
                        onDrag = { change, _ -> line = line + change.position },
                        onDragEnd = {
                            val pts = line
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val spanX = (pts.maxOfOrNull { it.x } ?: 0f) - (pts.minOfOrNull { it.x } ?: 0f)
                            val spanY = (pts.maxOfOrNull { it.y } ?: 0f) - (pts.minOfOrNull { it.y } ?: 0f)
                            if (pts.size >= 8 && spanX > 24f && spanY > 24f) {
                                val step = maxOf(1, pts.size / 80)
                                send(ObjectSelect.Prompt.Lasso(pts.filterIndexed { i, _ -> i % step == 0 }.map { (it.x / w).coerceIn(0f, 1f) to (it.y / h).coerceIn(0f, 1f) }))
                            } else pts.firstOrNull()?.let { send(ObjectSelect.Prompt.Tap(it.x / w, it.y / h)) }
                            line = emptyList()
                        },
                        onDragCancel = { line = emptyList() },
                    )
                },
        ) {
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                found.forEach { f ->
                    val pts = f.outline.map { Offset(((it % SIDE) + 0.5f) / SIDE * this.size.width, ((it / SIDE) + 0.5f) / SIDE * this.size.height) }
                    drawPoints(pts, androidx.compose.ui.graphics.PointMode.Points, f.color, 4f, androidx.compose.ui.graphics.StrokeCap.Round)
                }
                if (line.size > 1) {
                    val path = androidx.compose.ui.graphics.Path().apply { moveTo(line[0].x, line[0].y); line.drop(1).forEach { lineTo(it.x, it.y) } }
                    drawPath(path, Color.White, style = Stroke(4f))
                    drawLine(Color.White.copy(alpha = 0.5f), line.last(), line[0], 2f)
                }
            }
        }
        Text("Sensitivity: higher takes in soft edges and shadows, lower keeps to the clear core. Try higher on old, soft photos.", style = MaterialTheme.typography.labelMedium)
        Slider(sensitivity, { sensitivity = it }, valueRange = 0f..1f)
        if (finding) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Finding people and objects…", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            TextButton(onClick = {
                finding = true
                note = null
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val jpeg = java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                            val cands = SubjectFinderAi.find(UrlConnectionTransport(), AiSettingsStore(context).configs(), jpeg)
                            val small = android.graphics.Bitmap.createScaledBitmap(bmp, SIDE, SIDE, true)
                            val px = IntArray(SIDE * SIDE).also { small.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
                            cands.mapIndexed { i, c ->
                                val box = ObjectSelect.Prompt.Box(c.x0, c.y0, c.x1, c.y1)
                                val mask = ObjectSelect.pick(px, SIDE, box, sensitivity)
                                Found(c.label, box, mask, ObjectSelect.outline(mask, SIDE), FOUND_COLORS[i % FOUND_COLORS.size])
                            }.filter { it.outline.isNotEmpty() }
                        }
                    }.onSuccess { found = it; note = if (it.isEmpty()) "Nothing clear found. Draw a line around it instead." else null }
                        .onFailure { note = it.message ?: "Could not ask the AI" }
                    finding = false
                }
            }) { Text("Find people & objects with AI") }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (found.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                found.forEach { f -> FilterChip(false, { send(f.box) }, label = { Text(f.label, color = f.color) }) }
            }
        }
    }
}
