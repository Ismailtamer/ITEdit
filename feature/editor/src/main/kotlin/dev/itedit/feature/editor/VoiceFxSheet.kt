package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ClipProcess

/** Voice effects (N-05): each one renders a new copy of the sound, so Undo brings the original back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceFxSheet(onPick: (ClipProcess) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Voice effects", style = MaterialTheme.typography.titleMedium)
            Text("Changes the clip's sound; the picture is untouched. Undo restores the original.", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClipProcess.VOICE_EFFECTS.forEach { fx ->
                    AssistChip(onClick = { onPick(fx); onDismiss() }, label = { Text(fx.label) })
                }
            }
        }
    }
}
