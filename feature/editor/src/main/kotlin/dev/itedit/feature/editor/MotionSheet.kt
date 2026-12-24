package dev.itedit.feature.editor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.PhotoMotionMath
import dev.itedit.core.project.PhotoMotionMath.KenBurnsPreset
import dev.itedit.core.project.PhotoMotionMath.LayerTransform
import dev.itedit.core.timeline.CameraMove
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.KenBurns
import dev.itedit.core.timeline.Parallax
import dev.itedit.core.timeline.SubjectZoom
import dev.itedit.core.timeline.ViewRect
import kotlin.math.roundToInt

private val EASINGS = listOf(Easing.LINEAR to "Linear", Easing.EASE_IN_OUT to "Smooth", Easing.EASE_IN to "Ease in", Easing.EASE_OUT to "Ease out")

/**
 * Photo motion panel (P3-07): Ken Burns pan and zoom with presets and editable start and end views, and 2.5D
 * parallax from an on-device depth map with camera-path presets. Every preset tile plays its move on this photo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MotionSheet(vm: EditorViewModel, clip: Clip, media: MediaRef, onDismiss: () -> Unit) {
    var tab by remember { mutableIntStateOf(if (clip.subjectZoom != null) 2 else if (clip.parallax != null) 1 else 0) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Photo motion", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (clip.kenBurns != null || clip.parallax != null || clip.subjectZoom != null) DeleteButton("Remove") { vm.setClipMotion(clip.id, null, null) }
            }
            SecondaryTabRow(selectedTabIndex = tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Ken Burns") })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text("3D parallax") })
                Tab(tab == 2, onClick = { tab = 2 }, text = { Text("Subject") })
            }
            when (tab) {
                0 -> KenBurnsPanel(vm, clip, media)
                1 -> ParallaxPanel(vm, clip, media)
                else -> SubjectZoomPanel(vm, clip, media)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KenBurnsPanel(vm: EditorViewModel, clip: Clip, media: MediaRef) {
    val pics by produceState(emptyList<ImageBitmap>(), media.id) { value = vm.photoMotion.tileLayers(media, null) }
    val kb = clip.kenBurns
    Text("Tap a move. It runs over the whole clip; make the clip longer for a slower move.", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (preset in KenBurnsPreset.entries) {
            val motion = preset.motion().copy(easing = kb?.easing ?: Easing.EASE_IN_OUT)
            MotionTile(preset.label, selected = kb != null && kb.start == preset.start && kb.end == preset.end, pics = pics, onClick = {
                vm.setClipMotion(clip.id, motion, null)
            }) { listOf(PhotoMotionMath.kenBurnsTransform(motion, it)) }
        }
    }
    if (kb == null) return
    EasingRow(kb.easing) { vm.setClipMotion(clip.id, kb.copy(easing = it), null) }
    var endSide by remember { mutableStateOf(false) }
    val view = if (endSide) kb.end else kb.start
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!endSide, onClick = { endSide = false }, label = { Text("Start") })
        FilterChip(endSide, onClick = { endSide = true }, label = { Text("End") })
        TextButton(onClick = { vm.setClipMotion(clip.id, kb.copy(start = kb.end, end = kb.start), null) }) { Text("Swap") }
        MotionFrame(pics, listOf(PhotoMotionMath.kenBurnsTransform(KenBurns(view, view), 0f)))
    }
    fun set(v: ViewRect) {
        val c = PhotoMotionMath.clamp(v)
        vm.setClipMotion(clip.id, if (endSide) kb.copy(end = c) else kb.copy(start = c), null)
    }
    ValueSlider("Zoom", view.zoom, ViewRect.MIN_ZOOM..3f, key = "$endSide${view}") { set(view.copy(zoom = it)) }
    ValueSlider("Left - right", view.cx, 0f..1f, key = "$endSide${view}") { set(view.copy(cx = it)) }
    ValueSlider("Top - bottom", view.cy, 0f..1f, key = "$endSide${view}") { set(view.copy(cy = it)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParallaxPanel(vm: EditorViewModel, clip: Clip, media: MediaRef) {
    val model by vm.photoMotion.model.collectAsStateWithLifecycle()
    val busy by vm.photoMotion.busy.collectAsStateWithLifecycle()
    val version by vm.photoMotion.layersVersion.collectAsStateWithLifecycle()
    val current = clip.parallax
    val base = current ?: Parallax()
    val pics by produceState(emptyList<ImageBitmap>(), media.id, base.layers, base.flipDepth, version) {
        value = vm.photoMotion.tileLayers(media, base)
    }
    val layered = pics.size > 1
    Text(
        "The photo is split into depth layers on your phone, and near layers move more than far ones. Hidden background is filled in.",
        style = MaterialTheme.typography.bodySmall,
    )
    when (val m = model) {
        PhotoMotionController.ModelState.Missing -> Column {
            Text("Needs the depth model once (about ${dev.itedit.core.media.DepthEstimator.APPROX_MB} MB, Depth Anything 3 Small). After that it works offline.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = vm.photoMotion::downloadModel) { Text("Download depth model") }
        }
        is PhotoMotionController.ModelState.Downloading -> Column(Modifier.fillMaxWidth()) {
            ProgressLine("Downloading depth model", m.percent.takeIf { it >= 0 })
        }
        PhotoMotionController.ModelState.Ready -> if (!layered && busy == null) {
            Button(onClick = { vm.applyParallax(clip.id, base) }) { Text("Find depth layers") }
        }
    }
    busy?.let {
        Text(it, style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val depths = if (layered) layerDepths(pics.size) else listOf(0.5f)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (move in CameraMove.entries) {
            val p = base.copy(move = move)
            MotionTile(move.label, selected = current?.move == move, pics = pics, onClick = { vm.applyParallax(clip.id, p) }) {
                PhotoMotionMath.layerTransforms(p.copy(strength = maxOf(p.strength, 0.6f)), depths, it)
            }
        }
    }
    if (current == null) return
    EasingRow(current.easing) { vm.applyParallax(clip.id, current.copy(easing = it)) }
    ValueSlider("Strength", current.strength, 0f..1f, key = current) { vm.applyParallax(clip.id, current.copy(strength = it)) }
    ValueSlider("Still point (far - near)", current.focus, 0f..1f, key = current) { vm.applyParallax(clip.id, current.copy(focus = it)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Layers", style = MaterialTheme.typography.labelLarge)
        for (n in Parallax.MIN_LAYERS..Parallax.MAX_LAYERS) {
            FilterChip(current.layers == n, onClick = { vm.applyParallax(clip.id, current.copy(layers = n)) }, label = { Text("$n") })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Swap near and far", style = MaterialTheme.typography.labelLarge)
            Text("Use it if the background moves more than the subject.", style = MaterialTheme.typography.bodySmall)
        }
        Switch(current.flipDepth, onCheckedChange = { vm.applyParallax(clip.id, current.copy(flipDepth = it)) })
    }
}

/** Subject zoom (P3-07b): tap or box a person or thing; only it grows, the rest of the photo stays. */
@Composable
private fun SubjectZoomPanel(vm: EditorViewModel, clip: Clip, media: MediaRef) {
    val busy by vm.cutoutBusy.collectAsStateWithLifecycle()
    val z = clip.subjectZoom
    var repick by remember(z?.matteId) { mutableStateOf(false) }
    val progress = busy
    if (progress != null) {
        Text("Finding the subject… $progress%", style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (z == null || repick) {
        Text(
            "Draw a line around the person or thing, tap it, or let the AI find it. Only that subject zooms smoothly; the rest of the photo stays. " +
                "Nothing is invented: its own pixels are just scaled. Found on your phone, offline.",
            style = MaterialTheme.typography.bodySmall,
        )
        PickFrame(media, clip.sourceStartUs) { prompt, sens -> repick = false; vm.pickSubjectZoom(clip, media, prompt, sens) }
        return
    }
    EasingRow(z.easing) { vm.setClipMotion(clip.id, null, null, z.copy(easing = it)) }
    ValueSlider("Subject zoom", z.zoom, 1f..SubjectZoom.MAX_ZOOM, key = z) { vm.setClipMotion(clip.id, null, null, z.copy(zoom = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Zoom out instead", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Switch(z.reverse, onCheckedChange = { vm.setClipMotion(clip.id, null, null, z.copy(reverse = it)) })
    }
    TextButton(onClick = { repick = true }) { Text("Pick another subject") }
}

/** Tile layers only carry pictures, so their depths are spread evenly; close enough for a preview. */
private fun layerDepths(n: Int) = List(n) { (it + 0.5f) / n }

@Composable
private fun EasingRow(easing: Easing, onPick: (Easing) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((e, label) in EASINGS) FilterChip(easing == e, onClick = { onPick(e) }, label = { Text(label) })
    }
}

/** A slider that previews while dragging and commits one undo step on release. */
@Composable
private fun ValueSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: Any, onDone: (Float) -> Unit) {
    var drag by remember(key) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(120.dp))
        Slider(drag, onValueChange = { drag = it }, valueRange = range, onValueChangeFinished = { onDone(drag) }, modifier = Modifier.weight(1f))
        Text("${(drag * 100).roundToInt() / 100f}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(36.dp))
    }
}

/** A preset tile that plays its move on loop, like the effect tiles. */
@Composable
private fun MotionTile(label: String, selected: Boolean, pics: List<ImageBitmap>, onClick: () -> Unit, transforms: (Float) -> List<LayerTransform>) {
    val loop = rememberInfiniteTransition(label = "motion")
    val t by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(LOOP_MS, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.width(72.dp).clip(shape).clickable(onClick = onClick).padding(2.dp)) {
        Canvas(
            Modifier.size(68.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
        ) { drawLayers(pics, transforms(t)) }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(68.dp).padding(top = 2.dp),
        )
    }
}

/** A still view of one frame of a move (the Ken Burns start or end window). */
@Composable
private fun MotionFrame(pics: List<ImageBitmap>, transforms: List<LayerTransform>) {
    Canvas(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        drawLayers(pics, transforms)
    }
}

/**
 * Draws [pics] back to front with [xf] the way the renderer does, with the photo filling the square tile (center
 * crop). A transform maps picture point p to frame point `(p - 0.5) * scale + 0.5 + d`.
 */
private fun DrawScope.drawLayers(pics: List<ImageBitmap>, xf: List<LayerTransform>) {
    val first = pics.firstOrNull() ?: return
    val fill = maxOf(size.width / first.width, size.height / first.height)
    val pw = first.width * fill
    val ph = first.height * fill
    val left = (size.width - pw) / 2
    val top = (size.height - ph) / 2
    clipRect {
        pics.forEachIndexed { i, img ->
            val t = xf.getOrNull(i) ?: xf.lastOrNull() ?: return@forEachIndexed
            val x = left + pw * (0.5f - 0.5f * t.scale + t.dx)
            val y = top + ph * (0.5f - 0.5f * t.scale + t.dy)
            withTransform({
                translate(x, y)
                scale(pw * t.scale / img.width, ph * t.scale / img.height, pivot = Offset.Zero)
            }) { drawImage(img) }
        }
    }
}

private const val LOOP_MS = 2600
