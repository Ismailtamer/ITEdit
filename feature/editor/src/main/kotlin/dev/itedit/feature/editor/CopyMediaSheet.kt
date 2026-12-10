package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * "Copy media": copies every file the project uses to a safe place so it keeps working if the originals move.
 * The place is the project's own folder, or a folder picked with Browse, remembered until changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CopyMediaSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val folder by vm.mediaCopyFolder.collectAsStateWithLifecycle()
    val browse = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setMediaCopyFolder) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Copy media", style = MaterialTheme.typography.titleLarge)
            Text(
                "Copies every video, photo and audio file this project uses, so it keeps working even if you move or delete the originals.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Save copies to", style = MaterialTheme.typography.titleSmall)
            Text(
                folder?.let { "\"$it\" folder (in a subfolder named after the project)" } ?: "This project's folder (its media folder)",
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { browse.launch(null) }) { Text("Browse…") }
                if (folder != null) TextButton(onClick = { vm.setMediaCopyFolder(null) }) { Text("Use project folder") }
            }
            Button(onClick = { onDismiss(); vm.collectMedia() }, modifier = Modifier.fillMaxWidth()) { Text("Copy now") }
        }
    }
}
