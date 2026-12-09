package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import dev.itedit.core.timeline.MaskShape
import dev.itedit.core.timeline.Prop

/** Mask panel (P2-12): shape, position, size, rotation, feather, corner roundness and invert. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaskSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val mask = clip.mask
    val set = { m: Mask? -> vm.setClipMask(clip.id, m) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Invert", Modifier.weight(1f))
                    Switch(checked = mask.invert, onCheckedChange = { set(mask.copy(invert = it)) })
                }
            }
        }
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
