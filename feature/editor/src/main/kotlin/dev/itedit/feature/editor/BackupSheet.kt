package dev.itedit.feature.editor

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.LibraryBackup

/**
 * "Back up to Google Drive": every project goes into one zip file the user creates once through the system file
 * picker (choosing Drive there). Drive uploads it and keeps older versions; no sign-in or API key is needed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val status by Backups.status.collectAsStateWithLifecycle()
    // Store values aren't observable; bump this after changing them so the sheet re-reads.
    var refresh by remember { mutableStateOf(0) }
    val file = remember(refresh, status) { vm.backupFile }
    val last = remember(refresh, status) { vm.lastBackupAtMs }
    var auto by remember { mutableStateOf(vm.autoBackup) }
    var allMedia by remember { mutableStateOf(vm.backupAllMedia) }
    var pendingRestore by rememberSaveable { mutableStateOf<String?>(null) }

    val chooseFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { vm.setBackupFile(it); refresh++ }
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val backup = pendingRestore
        pendingRestore = null
        if (tree != null && backup != null) vm.restoreBackup(Uri.parse(backup), tree)
    }
    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val folder = vm.projectsFolder
        if (folder != null) vm.restoreBackup(uri, folder) else {
            pendingRestore = uri.toString()
            chooseFolder.launch(null)
        }
    }

    ModalBottomSheet(onDismissRequest = { Backups.clear(); onDismiss() }) {
        Column(
            Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Back up to Google Drive", style = MaterialTheme.typography.titleLarge)
            Text(
                "Projects save on this phone as you edit. A copy of all of them goes to one file in your Google " +
                    "Drive, so you can restore everything on a new phone. It's free and uses your Drive storage.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when (val s = status) {
                is Backups.Status.Running -> {
                    Text("${if (s.restoring) "Restoring" else "Backing up"} ${s.percent}%", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is Backups.Status.Done -> Text(s.message, color = MaterialTheme.colorScheme.primary)
                is Backups.Status.Failed -> Text("Backup didn't finish: ${s.reason}", color = MaterialTheme.colorScheme.error)
                Backups.Status.Idle -> Text(
                    when {
                        file == null -> "No backup yet"
                        last == 0L -> "Backup file: ${vm.backupFileName(file)}. Not backed up yet"
                        else -> "Backup file: ${vm.backupFileName(file)}. Last backup " +
                            DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            val running = status is Backups.Status.Running
            if (file == null) {
                Button(onClick = { chooseFile.launch(LibraryBackup.FILE_NAME) }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose a file in Google Drive")
                }
                Text(
                    "On the next screen, open the menu, pick Drive and a folder, then tap Save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = vm::backUpNow, enabled = !running, modifier = Modifier.weight(1f)) { Text("Back up now") }
                    TextButton(onClick = { chooseFile.launch(LibraryBackup.FILE_NAME) }, enabled = !running) { Text("Change file") }
                }
            }

            SwitchRow(
                "Back up automatically",
                "After you stop editing for 2 minutes and when you leave a project",
                auto,
            ) { auto = it; vm.autoBackup = it }
            SwitchRow(
                "Include gallery videos and photos",
                "Off: project files, voiceovers, speech and copied media only. Gallery files are usually in Google " +
                    "Photos already. On: everything, but the backup gets much bigger.",
                allMedia,
            ) { allMedia = it; vm.backupAllMedia = it; refresh++ }

            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { pickBackup.launch(arrayOf("application/zip", "application/octet-stream")) },
                enabled = !running,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Restore from a backup") }
            Text(
                "Adds projects that aren't on this phone yet. Nothing here is replaced.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
