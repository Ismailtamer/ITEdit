package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.itedit.core.media.CutoutMattes
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.media.Inpainter
import dev.itedit.core.project.CleanPlate
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.ObjectSelect
import dev.itedit.core.project.Erasing
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import dev.itedit.core.whisper.WhisperModels
import dev.itedit.core.timeline.Erase
import dev.itedit.core.timeline.EraseArea
import dev.itedit.core.timeline.EraseKey
import dev.itedit.core.timeline.LumaFrame
import dev.itedit.core.timeline.PatchTracker
import dev.itedit.core.timeline.TrackSample
import dev.itedit.core.timeline.Tracking
import dev.itedit.core.timeline.EraseStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.min

private enum class EraseTool(val label: String) { BOX("▭ Box"), OVAL("◯ Oval"), BRUSH("🖌 Brush"), TAP("👆 Tap object") }

/**
 * Remove text and watermarks (P3-08b): the clip's frame at the playhead; draw boxes, ovals or brush strokes over
 * the text or logo, or let auto-detect find logos and burned-in text that stay put. "Preview" shows the fill on
 * this frame; Apply fills the areas live on every frame in preview and export (the file is never changed).
 * Tap an area to remove it.
 */
@Composable
internal fun EraseEditor(vm: EditorViewModel, clip: Clip, media: MediaRef, playheadUs: Long, onDismiss: () -> Unit) {
    // A tracked watermark was drawn on its origin frame, so reopen on that frame.
    val sourceUs = clip.erase?.takeIf { it.track.isNotEmpty() }?.trackOriginUs ?: playheadUs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cleaning by remember { mutableStateOf<String?>(null) }
    val frame by produceState<Bitmap?>(null, media.id, sourceUs) {
        value = withContext(Dispatchers.IO) { FrameGrabber.still(context, media, uriOf(media), sourceUs, 1280) }
    }
    var erase by remember(clip.id) { mutableStateOf(clip.erase ?: Erase()) }
    val undo = remember(clip.id) { mutableStateListOf<Erase>() }
    // Marks that moved make the AI picture stale.
    fun change(next: Erase) { undo += erase; erase = if (next.areas != erase.areas || next.strokes != erase.strokes) next.copy(patch = null, matteId = null) else next }
    var tool by remember { mutableStateOf(EraseTool.BOX) }
    var brush by remember { mutableStateOf(0.025f) }
    var preview by remember { mutableStateOf(false) }
    var detecting by remember { mutableStateOf(false) }
    var tracking by remember { mutableStateOf(false) }
    var aiStatus by remember { mutableStateOf<String?>(null) }
    val tam by vm.edgeTam.state.collectAsState()
    val objectBusy by vm.cutoutBusy.collectAsState()
    // Tap or box an object: EdgeTAM finds it on this frame and follows it through the clip (a background job with a percentage).
    fun pickObject(prompt: ObjectSelect.Prompt) {
        if (tam != EdgeTamController.State.Ready) return vm.say("Download the EdgeTAM model first (button below).")
        vm.eraseObject(clip, media, sourceUs, prompt) { id -> undo += erase; erase = Erase(feather = erase.feather, matteId = id) }
    }
    val filled by produceState<Bitmap?>(null, frame, erase, preview) {
        val src = frame
        value = if (!preview || src == null || erase.isEmpty) null else withContext(Dispatchers.Default) {
            erase.patch?.let { BitmapFactory.decodeFile(Inpainter.patchFile(context, it).path) } ?: fillPreview(context, src, erase, sourceUs)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Remove text & watermarks", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bmp = frame
                if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height)) {
                        Image((filled ?: bmp).asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        if (!preview) EraseCanvas(erase, tool, brush, bmp.width.toFloat() / bmp.height, ::change) { prompt -> pickObject(prompt) }
                    }
                }
            }
            objectBusy?.let { ProgressLine("Finding the object in every frame…", it) }
            if (tool == EraseTool.TAP && !preview) {
                when (val m = tam) {
                    EdgeTamController.State.Missing -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Tap an object to remove it from the whole clip. Needs the EdgeTAM model once (about ${dev.itedit.core.media.EdgeTam.APPROX_MB} MB).", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = vm.edgeTam::download) { Text("Download") }
                    }
                    is EdgeTamController.State.Downloading -> ProgressLine("Downloading EdgeTAM model", m.percent.takeIf { it >= 0 })
                    EdgeTamController.State.Ready -> Text("Tap the object, or drag a box around it. It is followed through the clip and filled from its surroundings.", color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (t in EraseTool.entries) FilterChip(selected = tool == t && !preview, onClick = { tool = t; preview = false }, label = { Text(t.label) })
                if (erase.matteId != null) FilterChip(selected = true, onClick = { change(erase.copy(matteId = null)) }, label = { Text("👆 Object erase ✕") })
                FilterChip(
                    selected = false,
                    enabled = !detecting,
                    onClick = {
                        detecting = true
                        scope.launch {
                            val found = vm.detectEraseAreas(clip, media)
                            detecting = false
                            if (found.isEmpty()) vm.say("Nothing found. Draw a box over the text or logo.")
                            else change(erase.copy(areas = erase.areas + found))
                        }
                    },
                    label = { Text(if (detecting) "Finding…" else "✦ Auto-detect") },
                )
                FilterChip(
                    selected = false,
                    enabled = !detecting && aiStatus == null && frame != null,
                    onClick = {
                        val src = frame
                        if (src != null) {
                            detecting = true
                            scope.launch {
                                val (areas, lines) = withContext(Dispatchers.Default) { smartDetect(src) }
                                detecting = false
                                if (areas.isEmpty() && lines.isEmpty()) vm.say("Nothing found. Box one copy of the mark, then tap Find copies.")
                                else {
                                    val next = erase.copy(areas = erase.areas + areas, strokes = erase.strokes + lines)
                                    change(next)
                                    val key = runCatching { aiFill(context, src, next) { aiStatus = it } }
                                        .onFailure { vm.say("AI fill failed (${it.message}). The normal fill stays on.") }.getOrNull()
                                    aiStatus = null
                                    if (key != null) { undo += erase; erase = erase.copy(patch = key); preview = true }
                                    vm.say("Found ${areas.size} marks and ${lines.size} line pieces.")
                                }
                            }
                        }
                    },
                    label = { Text(if (detecting) "Finding…" else "⚡ Smart remove") },
                )
                FilterChip(
                    selected = false,
                    enabled = !detecting && frame != null && erase.areas.isNotEmpty(),
                    onClick = {
                        val src = frame
                        val template = erase.areas.last()
                        if (src != null) {
                            detecting = true
                            scope.launch {
                                val found = withContext(Dispatchers.Default) { findCopies(src, template, erase.areas) }
                                detecting = false
                                if (found.isEmpty()) vm.say("No more copies found. Box one clear copy of the mark and try again.")
                                else { change(erase.copy(areas = erase.areas + found)); vm.say("Found ${found.size} more copies.") }
                            }
                        }
                    },
                    label = { Text("⧉ Find copies") },
                )
                FilterChip(
                    selected = erase.track.isNotEmpty(),
                    enabled = !tracking && erase.matteId == null && (erase.track.isNotEmpty() || !erase.isEmpty),
                    onClick = {
                        if (erase.track.isNotEmpty()) change(erase.copy(track = emptyList(), trackOriginUs = 0L))
                        else {
                            tracking = true
                            scope.launch {
                                val keys = withContext(Dispatchers.Default) { trackErase(context, clip, media, erase, sourceUs) }
                                tracking = false
                                if (keys.size < 2) vm.say("Could not follow it. Box a clear, high-contrast logo and try again.")
                                else change(erase.copy(track = keys, trackOriginUs = sourceUs))
                            }
                        }
                    },
                    label = { Text(if (tracking) "Following…" else if (erase.track.isNotEmpty()) "⤳ Following ✕" else "⤳ Follow movement") },
                )
                FilterChip(
                    selected = erase.patch != null && erase.patch?.startsWith(PLATE_PREFIX) != true,
                    enabled = aiStatus == null && frame != null && erase.matteId == null && (erase.patch != null || !erase.isEmpty),
                    onClick = {
                        val src = frame
                        if (erase.patch != null) change(erase.copy(patch = null))
                        else if (src != null) {
                            scope.launch {
                                val key = runCatching { aiFill(context, src, erase) { aiStatus = it } }
                                    .onFailure { vm.say("AI fill failed (${it.message}). The normal fill stays on.") }.getOrNull()
                                aiStatus = null
                                if (key != null) { undo += erase; erase = erase.copy(patch = key); preview = true }
                            }
                        }
                    },
                    label = { Text(aiStatus ?: if (erase.patch != null) "✨ AI fill ✕" else "✨ AI fill") },
                )
                val isPlate = erase.patch?.startsWith(PLATE_PREFIX) == true
                FilterChip(
                    selected = isPlate,
                    enabled = cleaning == null && erase.matteId == null && (isPlate || (!erase.isEmpty && erase.track.isEmpty())),
                    onClick = {
                        if (isPlate) change(erase.copy(patch = null))
                        else scope.launch {
                            cleaning = "Reading frames…"
                            val key = try {
                                cleanPlate(context, media, clip) { cleaning = it }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                vm.say("Clean plate failed (${e.message}).")
                                null
                            }
                            cleaning = null
                            if (key != null) { undo += erase; erase = erase.copy(patch = key); preview = true }
                        }
                    },
                    label = { Text(cleaning ?: if (isPlate) "🧹 Clean plate ✕" else "🧹 Clean plate (moving object, locked camera)") },
                )
                FilterChip(selected = preview, onClick = { preview = !preview }, label = { Text("👁 Preview") })
            }
            if (tool == EraseTool.BRUSH && !preview) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brush size", Modifier.width(96.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(brush, { brush = it }, valueRange = 0.005f..0.08f, modifier = Modifier.weight(1f))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Soft edge", Modifier.width(96.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                Slider(erase.feather, { erase = erase.copy(feather = it) }, valueRange = 0.001f..0.03f, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { undo.removeLastOrNull()?.let { erase = it } }, enabled = undo.isNotEmpty()) { Text("Undo") }
                TextButton(onClick = { change(Erase(feather = erase.feather)) }, enabled = !erase.isEmpty) { Text("Clear") }
                Box(Modifier.weight(1f))
                Button(onClick = { vm.setErase(clip.id, erase); onDismiss() }) { Text("Apply") }
            }
        }
    }
}

/** Drawing layer: boxes and ovals by dragging corner to corner, brush strokes, tap to remove an area. */
@Composable
private fun EraseCanvas(erase: Erase, tool: EraseTool, brush: Float, aspect: Float, onChange: (Erase) -> Unit, onPickObject: (ObjectSelect.Prompt) -> Unit) {
    val current by rememberUpdatedState(erase)
    val currentTool by rememberUpdatedState(tool)
    val currentBrush by rememberUpdatedState(brush)
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    val stroke = remember { mutableStateListOf<Offset>() }
    Canvas(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val x = p.x / size.width; val y = p.y / size.height
                    if (currentTool == EraseTool.TAP) return@detectTapGestures onPickObject(ObjectSelect.Prompt.Tap(x, y))
                    val hit = current.areas.lastOrNull { x in it.x..(it.x + it.w) && y in it.y..(it.y + it.h) }
                    if (hit != null) onChange(current.copy(areas = current.areas - hit))
                    else {
                        val s = current.strokes.lastOrNull { s -> s.points.chunked(2).any { (sx, sy) -> abs(sx - x) * aspect < s.radius && abs(sy - y) < s.radius } }
                        if (s != null) onChange(current.copy(strokes = current.strokes - s))
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { p -> dragStart = p; dragEnd = p; stroke.clear(); stroke += p },
                    onDragEnd = {
                        val a = dragStart; val b = dragEnd
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        if (currentTool == EraseTool.TAP) {
                            if (a != null && b != null && abs(a.x - b.x) > 12f && abs(a.y - b.y) > 12f) {
                                onPickObject(ObjectSelect.Prompt.Box(a.x / w, a.y / h, b.x / w, b.y / h))
                            }
                        } else if (currentTool == EraseTool.BRUSH) {
                            val pts = stroke.flatMap { listOf((it.x / w).coerceIn(0f, 1f), (it.y / h).coerceIn(0f, 1f)) }
                            if (pts.size >= 2) onChange(current.copy(strokes = current.strokes + EraseStroke(pts, currentBrush)))
                        } else if (a != null && b != null) {
                            val x0 = (min(a.x, b.x) / w).coerceIn(0f, 1f); val y0 = (min(a.y, b.y) / h).coerceIn(0f, 1f)
                            val x1 = (maxOf(a.x, b.x) / w).coerceIn(0f, 1f); val y1 = (maxOf(a.y, b.y) / h).coerceIn(0f, 1f)
                            if (x1 - x0 > 0.005f && y1 - y0 > 0.005f) {
                                onChange(current.copy(areas = current.areas + EraseArea(x0, y0, x1 - x0, y1 - y0, oval = currentTool == EraseTool.OVAL)))
                            }
                        }
                        dragStart = null; dragEnd = null; stroke.clear()
                    },
                    onDragCancel = { dragStart = null; dragEnd = null; stroke.clear() },
                ) { change, _ ->
                    change.consume()
                    dragEnd = change.position
                    if (currentTool == EraseTool.BRUSH) stroke += change.position
                }
            },
    ) {
        val fill = Color(0x66FF3B30)
        val line = Color(0xFFFF3B30)
        for (a in erase.areas) {
            val tl = Offset(a.x * size.width, a.y * size.height)
            val sz = Size(a.w * size.width, a.h * size.height)
            if (a.oval) { drawOval(fill, tl, sz); drawOval(line, tl, sz, style = Stroke(1.5.dp.toPx())) }
            else { drawRect(fill, tl, sz); drawRect(line, tl, sz, style = Stroke(1.5.dp.toPx())) }
        }
        fun drawStroke(points: List<Offset>, radius: Float) {
            if (points.isEmpty()) return
            val path = Path().apply { moveTo(points[0].x, points[0].y); points.drop(1).forEach { lineTo(it.x, it.y) } }
            if (points.size == 1) drawCircle(fill, radius, points[0])
            else drawPath(path, fill, style = Stroke(radius * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        for (s in erase.strokes) drawStroke(s.points.chunked(2) { (x, y) -> Offset(x * size.width, y * size.height) }, s.radius * size.height)
        if (tool == EraseTool.BRUSH) drawStroke(stroke.toList(), brush * size.height)
        val a = dragStart; val b = dragEnd
        if (tool != EraseTool.BRUSH && a != null && b != null) {
            val tl = Offset(min(a.x, b.x), min(a.y, b.y))
            val sz = Size(abs(b.x - a.x), abs(b.y - a.y))
            if (tool == EraseTool.OVAL) drawOval(line, tl, sz, style = Stroke(2.dp.toPx())) else drawRect(line, tl, sz, style = Stroke(2.dp.toPx()))
        }
    }
}

private const val EraseGrowPx = 0.012f

private fun uriOf(media: MediaRef): Uri = Uri.parse(media.bundledPath ?: media.originalUri)

/** The fill on a copy of [src] at most 640 px long, with the same math as the export. */
private fun fillPreview(context: Context, src: Bitmap, erase: Erase, sourceUs: Long): Bitmap {
    val (w, h) = Erasing.fit(src.width, src.height, 640)
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    // Object erase replaces drawn marks (like the export): only the matte for this frame, a little widened.
    val mask = if (erase.matteId != null) FloatArray(w * h) else Erasing.mask(erase, w, h)
    erase.matteId?.let { CutoutMattes.load(context, it) }?.let { m ->
        val at = CutoutMath.frameAt(sourceUs, m.startUs, m.stepUs, m.count)
        val side = m.side
        val grow = (EraseGrowPx * w).toInt().coerceAtLeast(1)
        for (y in 0 until h) for (x in 0 until w) {
            var hit = 0f
            for ((dx, dy) in listOf(0 to 0, grow to 0, -grow to 0, 0 to grow, 0 to -grow)) {
                val sx = ((x + dx).coerceIn(0, w - 1) * side / w)
                val sy = ((y + dy).coerceIn(0, h - 1) * side / h)
                hit = maxOf(hit, (m.data[at.index * side * side + sy * side + sx].toInt() and 255) / 255f)
            }
            if (hit > 0.3f) mask[y * w + x] = 1f
        }
    }
    val out = Erasing.fill(px, w, h, mask)
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * Luma frames of [media] for auto-detect: six spread over [clip]'s source range for video (static marks stand out
 * against the motion), or the picture itself. Long side at most 320 px. Call off the main thread.
 */
internal fun eraseSamples(context: Context, clip: Clip, media: MediaRef): Triple<List<IntArray>, Int, Int> {
    val times = if (media.kind == MediaKind.IMAGE) listOf(0L) else (0 until 6).map { i ->
        clip.sourceStartUs + (clip.sourceEndUs - clip.sourceStartUs) * (2 * i + 1) / 12
    }
    var size = 0 to 0
    val frames = times.mapNotNull { t ->
        val bmp = FrameGrabber.still(context, media, uriOf(media), t, 320) ?: return@mapNotNull null
        if (size.first == 0) size = bmp.width to bmp.height
        val b = if (bmp.width == size.first && bmp.height == size.second) bmp else Bitmap.createScaledBitmap(bmp, size.first, size.second, true)
        val px = IntArray(size.first * size.second)
        b.getPixels(px, 0, size.first, 0, 0, size.first, size.second)
        Erasing.luma(px)
    }
    return Triple(frames, size.first, size.second)
}

/**
 * AI fill (P3-08c) of the marked areas on [src]: downloads the model once (about ${Inpainter.APPROX_MB} MB), paints a
 * picture at most 1024 px long and saves it. Returns the key for `Erase.patch`.
 */
private suspend fun aiFill(context: Context, src: Bitmap, erase: Erase, status: (String) -> Unit): String {
    if (!Inpainter.installed(context)) {
        status("Downloading…")
        WhisperModels.downloadTo(Inpainter.URL, Inpainter.modelFile(context), Inpainter.MIN_BYTES) { status("Downloading $it%") }
    }
    status("Filling…")
    return withContext(Dispatchers.Default) {
        val (w, h) = Erasing.fit(src.width, src.height, 1024)
        var cur = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h).also { cur.getPixels(it, 0, w, 0, 0, w, h) }
        // Only the strokes of the mark are painted (not whole boxes), one copy at a time so the model sees each one up
        // close instead of the whole picture squeezed into 512 px. Thin lines are rebuilt from their neighbours.
        val luma = Erasing.luma(px)
        val letters = erase.copy(strokes = emptyList())
        val tight = Erasing.tightMask(letters, luma, w, h)
        val parts = erase.areas.map { a ->
            val inside = Erasing.mask(Erase(areas = listOf(a), feather = 0.0001f), w, h)
            FloatArray(w * h) { if (inside[it] > 0.5f) tight[it] else 0f }
        }.filter { m -> m.any { it > 0f } }
        Inpainter.open(context).use { model ->
            parts.forEachIndexed { i, mask ->
                status("Filling ${i + 1}/${parts.size}…")
                cur = model.fill(cur, mask)
            }
        }
        if (erase.strokes.isNotEmpty()) {
            val lineMask = Erasing.mask(erase.copy(areas = emptyList(), feather = 0.0001f), w, h)
            val now = IntArray(w * h).also { cur.getPixels(it, 0, w, 0, 0, w, h) }
            cur = Bitmap.createBitmap(Erasing.fill(now, w, h, lineMask), w, h, Bitmap.Config.ARGB_8888)
        }
        val key = java.util.UUID.randomUUID().toString()
        val file = Inpainter.patchFile(context, key).also { it.parentFile?.mkdirs() }
        file.outputStream().use { cur.compress(Bitmap.CompressFormat.PNG, 100, it) }
        key
    }
}

/** Keys of clean-plate pictures start with this, so they can be told from AI fills when the editor reopens. */
private const val PLATE_PREFIX = "plate-"

/**
 * Clean plate (moving object on a locked-off shot): the median of 9 frames spread over [clip], saved as the fill
 * picture for the marked areas. Returns the key for `Erase.patch`.
 */
private suspend fun cleanPlate(context: Context, media: MediaRef, clip: Clip, status: (String) -> Unit): String = withContext(Dispatchers.Default) {
    val times = CleanPlate.sampleTimes(clip.sourceStartUs, clip.sourceEndUs)
    var w = 0; var h = 0
    val frames = times.mapIndexed { i, us ->
        status("Reading frames ${i + 1}/${times.size}…")
        val b = FrameGrabber.still(context, media, uriOf(media), us, 1024) ?: throw IllegalStateException("could not read a frame")
        try {
            if (w == 0) { w = b.width; h = b.height }
            if (b.width != w || b.height != h) throw IllegalStateException("frame sizes differ")
            IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        } finally {
            b.recycle()
        }
    }
    status("Building the background…")
    val plate = Bitmap.createBitmap(CleanPlate.median(frames), w, h, Bitmap.Config.ARGB_8888)
    val key = PLATE_PREFIX + java.util.UUID.randomUUID().toString()
    val file = Inpainter.patchFile(context, key).also { it.parentFile?.mkdirs() }
    file.outputStream().use { plate.compress(Bitmap.CompressFormat.PNG, 100, it) }
    key
}

/** Tiled watermark text and the thin straight lines across [src], found on a picture of at most 640 px. */
private fun smartDetect(src: Bitmap): Pair<List<EraseArea>, List<EraseStroke>> {
    val (w, h) = Erasing.fit(src.width, src.height, 640)
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val luma = Erasing.luma(IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) })
    return Erasing.detectTiled(luma, w, h) to Erasing.detectLines(luma, w, h)
}

/** Other copies of [template] on [src] (a tiled watermark), found on a picture of at most 480 px. */
private fun findCopies(src: Bitmap, template: EraseArea, existing: List<EraseArea>): List<EraseArea> {
    val (w, h) = Erasing.fit(src.width, src.height, 480)
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    return Erasing.findCopies(Erasing.luma(px), w, h, template, existing)
}

private const val FOLLOW_STEP_US = 83_333L
private const val FOLLOW_MAX_STEPS = 720
private const val FOLLOW_LOST_IN_A_ROW = 4

/**
 * Follows the largest marked area of [erase], drawn on the frame at [originUs], forward to the end and back to the
 * start of [clip]'s source range with [PatchTracker]. Returns drift keys (0 at the origin), or fewer than two when
 * nothing could be followed. Call off the main thread.
 */
private suspend fun trackErase(context: Context, clip: Clip, media: MediaRef, erase: Erase, originUs: Long): List<EraseKey> {
    val a = erase.areas.maxByOrNull { it.w * it.h }
    val cx = a?.let { it.x + it.w / 2 } ?: erase.strokes.firstOrNull()?.points?.let { p -> p.filterIndexed { i, _ -> i % 2 == 0 }.average().toFloat() } ?: return emptyList()
    val cy = a?.let { it.y + it.h / 2 } ?: erase.strokes.first().points.let { p -> p.filterIndexed { i, _ -> i % 2 == 1 }.average().toFloat() }
    val size = a?.let { maxOf(it.w, it.h) } ?: 0.1f
    val uri = uriOf(media)
    fun luma(t: Long): LumaFrame? {
        val bmp = FrameGrabber.still(context, media, uri, t, 320) ?: return null
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        return LumaFrame(bmp.width, bmp.height, Erasing.luma(px)).also { bmp.recycle() }
    }
    val first = luma(originUs) ?: return emptyList()
    val half = (size * first.w / 2).toInt().coerceIn(6, 28)
    fun run(dir: Long): List<TrackSample> {
        val tracker = PatchTracker(first, cx * first.w, cy * first.h, half, search = (half * 2).coerceIn(24, 40))
        val out = mutableListOf<TrackSample>()
        var lost = 0
        var t = originUs + dir * FOLLOW_STEP_US
        var n = 0
        while (t in clip.sourceStartUs..clip.sourceEndUs && n++ < FOLLOW_MAX_STEPS) {
            val f = luma(t)?.takeIf { it.w == first.w && it.h == first.h } ?: break
            val s = tracker.next(f)
            if (s.lost) { if (++lost >= FOLLOW_LOST_IN_A_ROW) break } else { lost = 0; out += TrackSample(t, s.x / first.w, s.y / first.h) }
            t += dir * FOLLOW_STEP_US
        }
        return out
    }
    coroutineContext.ensureActive()
    val back = run(-1).reversed()
    coroutineContext.ensureActive()
    val fwd = run(1)
    val all = back + TrackSample(originUs, cx, cy) + fwd
    val pts = Tracking.simplify(Tracking.smooth(all)).distinctBy { it.timelineUs }
    return pts.map { EraseKey(it.timelineUs, it.x - cx, it.y - cy) }
}
