package dev.itedit.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.FootageSearch
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.TranscriptCuts

/**
 * Search footage by words: type what was said (Arabic or English) and tap a result to move the playhead there.
 * Uses the words kept by auto captions, so it works offline. The pinned button always jumps to the best match.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FootageSearchSheet(vm: EditorViewModel, doc: ProjectDocument, onMakeCaptions: () -> Unit, onDismiss: () -> Unit) {
    val words = remember(doc.timeline, doc.words) { TranscriptCuts.words(doc) }
    var query by remember { mutableStateOf("") }
    val hits = remember(words, query) { FootageSearch.search(words, query) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Search footage by words", style = MaterialTheme.typography.titleLarge)
            if (words.isEmpty()) {
                Text("No words yet. Make auto captions first, then you can search what was said.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { onDismiss(); onMakeCaptions() }, modifier = Modifier.fillMaxWidth()) { Text("Make auto captions") }
            } else {
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("What was said, e.g. the sea / البحر") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    query.isBlank() -> Text("Searches the spoken words of your main track, in Arabic or English.", style = MaterialTheme.typography.bodySmall)
                    hits.isEmpty() -> Text("No match. Try fewer or simpler words.", style = MaterialTheme.typography.bodyMedium)
                    else -> LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(hits) { h ->
                            Column(Modifier.fillMaxWidth().clickable { vm.seekTo(h.startUs) }.padding(vertical = 8.dp)) {
                                Text(timeLabel(h.startUs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(h.text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Button(
                    onClick = { hits.firstOrNull()?.let { vm.seekTo(it.startUs) } },
                    enabled = hits.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hits.isEmpty()) "Type to search" else "Jump to best match (${hits.size} found)") }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
            }
        }
    }
}

private fun timeLabel(us: Long): String {
    val s = us / 1_000_000
    return "%d:%02d".format(s / 60, s % 60)
}
