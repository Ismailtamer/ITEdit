package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip

/** Find beats (N-03): marks the selected clip's beats on the ruler; cuts and moves snap to them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BeatSheet(vm: EditorViewModel, clip: Clip, media: MediaRef, waveforms: WaveformCache, version: Int, onDismiss: () -> Unit) {
    var every by rememberSaveable { mutableIntStateOf(1) }
    val wf = remember(media.id, version) { waveforms.get(media) } // version bumps when a waveform loads
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Find beats", style = MaterialTheme.typography.titleMedium)
            Text(
                "Puts a ♪ mark on each beat of this clip. Splits, moves and trims snap to the marks (Snap on).",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "Every beat", 2 to "Every 2nd", 4 to "Every bar (4)").forEach { (n, label) ->
                    FilterChip(selected = every == n, onClick = { every = n }, label = { Text(label) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = wf != null, onClick = { wf?.let { vm.markBeats(clip.id, it, every) }; onDismiss() }) {
                    Text(if (wf == null) "Reading audio…" else "Mark beats")
                }
                OutlinedButton(onClick = { vm.snapCutsToBeats(); onDismiss() }) { Text("Cut to beats") }
                OutlinedButton(onClick = { vm.clearBeats(); onDismiss() }) { Text("Clear marks") }
            }
        }
    }
}
