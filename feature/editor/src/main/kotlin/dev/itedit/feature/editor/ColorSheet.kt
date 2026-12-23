package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.ColorControl
import dev.itedit.core.timeline.HslBand
import dev.itedit.core.timeline.Prop
import kotlin.math.roundToInt

/**
 * Clip color panel (P2-04): adjustment sliders, a row of looks (bundled LUTs plus imported `.cube` files) and
 * the look's strength. Sliders commit on release, so one drag is one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColorSheet(vm: EditorViewModel, clip: Clip, playheadUs: Long, onDismiss: () -> Unit) {
    val color = clip.color
    val set = { c: ColorAdjust -> vm.setClipColor(clip.id, c) }
    val looks = remember(clip.color.lut) { vm.luts.list() }
    var band by remember { mutableStateOf(HslBand.RED) }
    val importCube = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLut(clip.id, uri)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Color", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { set(ColorAdjust()) }) { Text("Reset") }
            }
            Text("Looks", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FxTile("None", color.lut == null, Triple(clip.mediaId, clip.sourceStartUs + clip.sourceEndUs, FxThumbnails.NONE), onClick = { set(color.copy(lut = null)) }) {
                    vm.fxThumb(clip, FxThumbnails.NONE)
                }
                for (look in looks) {
                    val id = FxThumbnails.look(look.id)
                    FxTile(look.name, color.lut == look.id, Triple(clip.mediaId, clip.sourceStartUs + clip.sourceEndUs, id), onClick = { set(color.copy(lut = look.id, lutIntensity = 1f)) }) {
                        vm.fxThumb(clip, id)
                    }
                }
                AssistChip(onClick = { importCube.launch(arrayOf("*/*")) }, label = { Text("Import .cube") })
            }
            val doc = vm.state.collectAsState().value.playable
            val refs = remember(doc, clip.id) {
                doc?.timeline?.tracks?.filter { it.kind == dev.itedit.core.timeline.TrackKind.VIDEO }?.flatMap { it.clips }.orEmpty()
                    .filter { it.id != clip.id }.mapNotNull { c -> doc?.mediaById(c.mediaId)?.takeIf { it.kind != dev.itedit.core.project.MediaKind.AUDIO }?.let { c to it } }
            }
            if (refs.isNotEmpty()) {
                Text("Match the look of another clip", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((c, m) in refs) AssistChip(onClick = { vm.matchColor(clip, c.id, playheadUs) }, label = { Text(m.displayName.take(18)) })
                }
            }
            if (color.lut != null) {
                ColorSlider("Strength", color.lutIntensity, 0f..1f, clip.id) { set(color.copy(lutIntensity = it)) }
            }
            for (c in ColorControl.entries) {
                // Keyframed in Adjust (P2-13): show and edit the value at the playhead.
                val keyed = Prop.entries.firstOrNull { it.color == c }?.takeIf { it in clip.props.more }
                if (keyed != null) {
                    ColorSlider("${c.label} ◆", vm.propAtPlayhead(clip, keyed), c.min..c.max, clip.id) { vm.setClipPropNow(clip.id, keyed, it) }
                } else {
                    ColorSlider(c.label, color.get(c), c.min..c.max, clip.id) { set(color.with(c, it)) }
                }
            }
            Text("HSL", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HslBand.entries.forEach { b ->
                    FilterChip(selected = band == b, onClick = { band = b }, label = { Text(b.label) })
                }
            }
            val (bh, bs, bl) = color.hslOf(band)
            ColorSlider("Hue", bh, -1f..1f, "${clip.id}-h-$band") { set(color.withHsl(band, it, bs, bl)) }
            ColorSlider("Saturation", bs, -1f..1f, "${clip.id}-s-$band") { set(color.withHsl(band, bh, it, bl)) }
            ColorSlider("Luminance", bl, -1f..1f, "${clip.id}-l-$band") { set(color.withHsl(band, bh, bs, it)) }
            Text("Curve", style = MaterialTheme.typography.labelLarge)
            listOf("Darks", "Mids", "Lights").forEachIndexed { i, name ->
                ColorSlider(name, color.curvePoint(i), 0f..1f, "${clip.id}-c$i") { set(color.withCurve(i, it)) }
            }
        }
    }
}

@Composable
private fun ColorSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(96.dp))
        Slider(
            value = drag,
            onValueChange = { drag = it },
            onValueChangeFinished = { onCommit(drag) },
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        TypeInValue("${(drag * 100).roundToInt()}", Modifier.width(40.dp).padding(start = 8.dp)) { onCommit((it / 100f).coerceIn(range)) }
    }
}
