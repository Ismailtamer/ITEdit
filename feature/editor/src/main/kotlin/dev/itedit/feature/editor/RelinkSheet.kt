package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.MediaRef

/**
 * Shown when a project opens with media that cannot be read (moved, renamed, SD card out). One tap scans a
 * folder and relinks every confident match; single items can be pointed at a file by hand (P1-10).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RelinkSheet(vm: EditorViewModel, missing: List<MediaRef>, onDismiss: () -> Unit) {
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.relinkFromFolder(uri)
    }
    var pickingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pickingFor
        if (uri != null && id != null) vm.relinkOne(id, uri)
        pickingFor = null
    }

    StudioSheetFrame(
        title = "${missing.size} media file${if (missing.size == 1) "" else "s"} not found",
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            Button(onClick = { pickFolder.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                Text("Find them in a folder")
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Later") }
        },
    ) {
            Text(
                "They were moved, renamed or deleted. Their clips play as gaps until relinked; nothing is lost.",
                style = MaterialTheme.typography.bodyMedium,
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(missing, key = { it.id }) { ref ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            ref.displayName,
                            Modifier.weight(1f),
                            style = bidiTextStyle(MaterialTheme.typography.bodyMedium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = {
                            pickingFor = ref.id
                            pickFile.launch(arrayOf(mimeFor(ref)))
                        }) { Text("Locate…") }
                    }
                }
            }
    }
}

private fun mimeFor(ref: MediaRef): String = when (ref.kind) {
    dev.itedit.core.project.MediaKind.VIDEO -> "video/*"
    dev.itedit.core.project.MediaKind.AUDIO -> "audio/*"
    dev.itedit.core.project.MediaKind.IMAGE -> "image/*"
}
