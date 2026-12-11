package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.MaskOp
import dev.itedit.core.timeline.MaskShape
import dev.itedit.core.timeline.Prop

/**
 * Mask panel (P2-12): shape, position, size, rotation, feather, corner roundness, expand and invert, plus up to
 * three more masks that add to, cut from or intersect the first (N-30).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaskSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val mask = clip.mask
    val set = { m: Mask? -> vm.setClipMask(clip.id, m) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Mask", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mask == null, onClick = { set(null) }, label = { Text("None") })
                MaskShape.entries.forEach { shape ->
                    FilterChip(
                        selected = mask?.shape == shape,
                        onClick = { set((mask ?: Mask()).copy(shape = shape)) },
                        label = { Text(shape.label) },
                    )
                }
            }
            if (mask != null) {
                val slider = @Composable { label: String, prop: Prop -> MaskPropSlider(vm, clip, mask, label, prop) }
                slider("X", Prop.MASK_X)
                slider("Y", Prop.MASK_Y)
                if (mask.shape != MaskShape.LINEAR) {
                    if (mask.shape != MaskShape.MIRROR) slider("Width", Prop.MASK_WIDTH)
                    slider("Height", Prop.MASK_HEIGHT)
                }
                slider("Rotate", Prop.MASK_ROTATION)
                slider("Feather", Prop.MASK_FEATHER)
                if (mask.shape == MaskShape.RECT) {
                    MaskSlider("Round", mask.roundness, 0f..1f, clip.id) { set(mask.copy(roundness = it)) }
                }
                MaskSlider("Expand", mask.expand, -Mask.MAX_EXPAND..Mask.MAX_EXPAND, clip.id) { set(mask.copy(expand = it)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Invert", Modifier.weight(1f))
                    Switch(checked = mask.invert, onCheckedChange = { set(mask.copy(invert = it)) })
                }
                val extras = clip.extraMasks
                extras.forEachIndexed { i, m ->
                    ExtraMask(i, m, clip.id, onChange = { n -> vm.setExtraMasks(clip.id, extras.toMutableList().also { it[i] = n }) }) {
                        vm.setExtraMasks(clip.id, extras.filterIndexed { j, _ -> j != i })
                    }
                }
                if (extras.size < Mask.MAX_EXTRA) {
                    OutlinedButton(onClick = {
                        vm.setExtraMasks(clip.id, extras + Mask(MaskShape.CIRCLE, width = 0.3f, height = 0.3f, op = MaskOp.SUBTRACT))
                    }) { Text("+ Add mask") }
                }
            }
        }
    }
}

/** One stacked mask (N-30): how it combines, its shape and its placement. Not keyframed. */
@Composable
private fun ExtraMask(index: Int, m: Mask, clipId: String, onChange: (Mask) -> Unit, onRemove: () -> Unit) {
    val key = "$clipId/$index"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Mask ${index + 2}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("Remove") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MaskOp.entries.forEach { op -> FilterChip(selected = m.op == op, onClick = { onChange(m.copy(op = op)) }, label = { Text(op.label) }) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MaskShape.entries.forEach { s -> FilterChip(selected = m.shape == s, onClick = { onChange(m.copy(shape = s)) }, label = { Text(s.label) }) }
    }
    MaskSlider("X", m.centerX, 0f..1f, key) { onChange(m.copy(centerX = it)) }
    MaskSlider("Y", m.centerY, 0f..1f, key) { onChange(m.copy(centerY = it)) }
    if (m.shape != MaskShape.LINEAR) {
        if (m.shape != MaskShape.MIRROR) MaskSlider("Width", m.width, 0.02f..2f, key) { onChange(m.copy(width = it)) }
        MaskSlider("Height", m.height, 0.02f..2f, key) { onChange(m.copy(height = it)) }
    }
    MaskSlider("Rotate", m.rotation, -180f..180f, key) { onChange(m.copy(rotation = it)) }
    MaskSlider("Feather", m.feather, 0f..1f, key) { onChange(m.copy(feather = it)) }
    MaskSlider("Expand", m.expand, -Mask.MAX_EXPAND..Mask.MAX_EXPAND, key) { onChange(m.copy(expand = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Invert", Modifier.weight(1f))
        Switch(checked = m.invert, onCheckedChange = { onChange(m.copy(invert = it)) })
    }
}

/** A mask setting; keyframed ones (P2-13, set in Adjust) show and edit the value at the playhead. */
@Composable
private fun MaskPropSlider(vm: EditorViewModel, clip: Clip, mask: Mask, label: String, prop: Prop) {
    val keyed = prop in clip.props.more
    MaskSlider(
        if (keyed) "$label ◆" else label,
        if (keyed) vm.propAtPlayhead(clip, prop) else prop.maskValue(mask),
        prop.min..prop.max,
        clip.id,
    ) { if (keyed) vm.setClipPropNow(clip.id, prop, it) else vm.setClipMask(clip.id, prop.setMask(mask, it)) }
}

@Composable
private fun MaskSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp))
        Slider(
            value = drag,
            onValueChange = { drag = it },
            onValueChangeFinished = { onCommit(drag) },
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
    }
}
