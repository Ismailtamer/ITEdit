package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.ProjectDocument

/**
 * Cut filler words (P3-03): "um", "uh" and similar on the main track, from the word timings auto captions keep.
 * Every cut is a suggestion with its own tick; the chosen ones are cut and closed up in one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FillerSheet(vm: EditorViewModel, doc: ProjectDocument, onDismiss: () -> Unit) {
    var tics by rememberSaveable { mutableStateOf(false) }
    val cuts = remember(doc.timeline, doc.words, tics) { Fillers.find(doc, tics) }
    // Hesitations start ticked; "like", "you know" and the rest start unticked because they are often real words.
    val picked = remember(cuts) { mutableStateListOf<Fillers.Cut>().apply { addAll(cuts.filter { Fillers.isHesitation(it.text.substringBefore(' ')) }) } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cut filler words", style = MaterialTheme.typography.titleLarge)
            Text("Runs on this phone. Untick any word you want to keep.", style = MaterialTheme.typography.bodySmall)
            FilterChip(selected = tics, onClick = { tics = !tics }, label = { Text("Also find like, you know, I mean") })
            if (cuts.isEmpty()) {
                Text(
                    if (doc.words.isEmpty()) {
                        "Make auto captions first (Captions, Auto captions, English) with \"Catch filler words\" turned on."
                    } else {
                        "No filler words found on the main track."
                    },
                )
            }
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(cuts, key = { it.startUs }) { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c in picked, { on -> if (on) picked += c else picked -= c })
                        Text("\"${c.text}\"  at ${formatTime(c.startUs)}  (${"%.2f".format(c.durationUs / 1e6)} s)")
                    }
                }
            }
            val saved = picked.sumOf { it.durationUs } / 1e6
            Button(
                onClick = { vm.cutFillers(picked.toList()); onDismiss() },
                enabled = picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Cut ${picked.size} filler words (${"%.1f".format(saved)} s shorter)") }
        }
    }
}
