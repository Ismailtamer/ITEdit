package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.timeline.Canvas
import dev.itedit.core.timeline.CanvasKind
import dev.itedit.core.timeline.Clip

/** Background canvas (N-07): what fills the bars when the clip's shape differs from the frame shape. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CanvasSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val current = clip.canvas
    var blur by remember(clip.id) { mutableFloatStateOf(current?.blur ?: 0.5f) }
    fun set(c: Canvas?) = vm.setCanvas(clip.id, c)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Canvas", style = MaterialTheme.typography.titleMedium)
            Text("Fills the bars around the clip, and shows when you shrink or move it.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = current == null, onClick = { set(null) }, label = { Text("None") })
                CanvasKind.entries.forEach { k ->
                    FilterChip(
                        selected = current?.kind == k,
                        onClick = { set((current ?: Canvas()).copy(kind = k)) },
                        label = { Text(k.label) },
                    )
                }
            }
            if (current != null) when (current.kind) {
                CanvasKind.BLUR -> {
                    Text("Blur ${(blur * 100).toInt()}", style = MaterialTheme.typography.labelMedium)
                    Slider(value = blur, onValueChange = { blur = it }, onValueChangeFinished = { set(current.copy(blur = blur)) })
                }
                CanvasKind.COLOR -> Swatches(TitleStyle.PALETTE, current.color, allowNone = false) { c -> c?.let { set(current.copy(color = it)) } }
                CanvasKind.GRADIENT -> {
                    Text("Top", style = MaterialTheme.typography.labelMedium)
                    Swatches(TitleStyle.PALETTE, current.color, allowNone = false) { c -> c?.let { set(current.copy(color = it)) } }
                    Text("Bottom", style = MaterialTheme.typography.labelMedium)
                    Swatches(TitleStyle.PALETTE, current.color2, allowNone = false) { c -> c?.let { set(current.copy(color2 = it)) } }
                }
            }
            OutlinedButton(onClick = { vm.setCanvas(clip.id, current, wholeTrack = true) }) { Text("Apply to all clips") }
        }
    }
}
