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
                MaskSlider("X", mask.centerX, 0f..1f, clip.id) { set(mask.copy(centerX = it)) }
                MaskSlider("Y", mask.centerY, 0f..1f, clip.id) { set(mask.copy(centerY = it)) }
                if (mask.shape != MaskShape.LINEAR) {
                    if (mask.shape != MaskShape.MIRROR) {
                        MaskSlider("Width", mask.width, 0.05f..3f, clip.id) { set(mask.copy(width = it)) }
                    }
                    MaskSlider("Height", mask.height, 0.05f..2f, clip.id) { set(mask.copy(height = it)) }
                }
                MaskSlider("Rotate", mask.rotation, -180f..180f, clip.id) { set(mask.copy(rotation = it)) }
                MaskSlider("Feather", mask.feather, 0f..1f, clip.id) { set(mask.copy(feather = it)) }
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
