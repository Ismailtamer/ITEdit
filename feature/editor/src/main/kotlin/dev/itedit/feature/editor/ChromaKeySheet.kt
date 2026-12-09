package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import dev.itedit.core.timeline.ChromaKey
import dev.itedit.core.timeline.Clip

/** Green-screen panel for layer clips (P2-05b): key color, strength, edge softness and spill removal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChromaKeySheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val key = clip.chromaKey
    val set = { k: ChromaKey? -> vm.setClipChromaKey(clip.id, k) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Green screen", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Switch(checked = key != null, onCheckedChange = { set(if (it) ChromaKey() else null) })
            }
            if (key != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = key.color == ChromaKey.GREEN, onClick = { set(key.copy(color = ChromaKey.GREEN)) }, label = { Text("Green") })
                    FilterChip(selected = key.color == ChromaKey.BLUE, onClick = { set(key.copy(color = ChromaKey.BLUE)) }, label = { Text("Blue") })
                }
                KeySlider("Strength", key.similarity, clip.id) { set(key.copy(similarity = it)) }
                KeySlider("Edge", key.smoothness, clip.id) { set(key.copy(smoothness = it)) }
                KeySlider("Spill", key.spill, clip.id) { set(key.copy(spill = it)) }
            }
        }
    }
}

@Composable
private fun KeySlider(label: String, value: Float, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(80.dp))
        Slider(value = drag, onValueChange = { drag = it }, onValueChangeFinished = { onCommit(drag) }, modifier = Modifier.weight(1f))
    }
}
