package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.Matching
import dev.itedit.core.project.SceneChanges
import dev.itedit.core.timeline.Clip

/**
 * Scenes and match (N-41): a very sensitive scan marks every cut, flash, fade and sudden motion on the ruler and names
 * each scene's camera move. From the scan and an optional script it suggests a mood (tap to search free music for it)
 * and B-roll cutaway spots with picture keywords. All on this phone; only the music search uses the network.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatchSheet(vm: EditorViewModel, clip: Clip, onMusic: (String) -> Unit, onStock: (String, Long, Long) -> Unit, onDismiss: () -> Unit) {
    val scan by vm.sceneScan.collectAsStateWithLifecycle()
    var sensitivity by rememberSaveable { mutableFloatStateOf(0.75f) }
    var script by rememberSaveable { mutableStateOf("") }
    val result = scan.result?.takeIf { scan.clipId == clip.id }
    val footage = result?.let { Matching.Footage(it.scenes, it.changes) }
    val moods = remember(script, result) { Matching.moods(script, footage).take(4) }
    val slots = remember(script, result) {
        if (script.isBlank()) emptyList()
        else Matching.brollSlots(
            Matching.evenSegments(script, clip.endUs - clip.startUs),
            result?.changes?.map { it.copy(timeUs = clip.timelineAt(it.timeUs) - clip.startUs) }.orEmpty(),
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Scenes & match", style = MaterialTheme.typography.titleMedium)
            Text("Finds sudden changes and camera moves in this clip, marks them on the ruler (⚡), then suggests music and B-roll that fit.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.5f to "Normal", 0.75f to "High", 0.95f to "Max").forEach { (v, label) ->
                    FilterChip(selected = sensitivity == v, onClick = { sensitivity = v }, label = { Text(label) })
                }
            }
            val progress = scan.progress
            if (progress != null && scan.clipId == clip.id) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.scanScenes(clip.id, sensitivity) }) { Text(if (result == null) "Scan clip" else "Scan again") }
                    OutlinedButton(onClick = { vm.clearSceneMarks() }) { Text("Clear ⚡ and 🎞 marks") }
                }
            }
            if (result != null) {
                val kinds = result.changes.groupingBy { it.kind }.eachCount()
                Text(
                    "${result.changes.size} changes: " + SceneChanges.Kind.entries.filter { it in kinds }.joinToString(", ") { "${kinds[it]} ${it.label.lowercase()}" }.ifEmpty { "none" },
                    style = MaterialTheme.typography.bodyMedium,
                )
                val moves = result.scenes.groupBy { it.move }.mapValues { (_, v) -> v.sumOf { it.durationUs } }.entries.sortedByDescending { it.value }.take(3)
                Text("Camera: " + moves.joinToString(", ") { it.key.label.lowercase() }, style = MaterialTheme.typography.bodySmall)
                if (result.changes.isNotEmpty()) {
                    OutlinedButton(onClick = { vm.addSoundDesign(clip.id); onDismiss() }) { Text("Add sound design (Real SFX)") }
                    Text("Puts a short real sound on every change, title and transition in this clip, on audio lanes you can edit. CC0 sounds, offline.", style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(
                value = script, onValueChange = { script = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                label = { Text("Script (optional): sharpens the mood and finds B-roll words") },
            )
            if (moods.isEmpty()) {
                Text(if (result == null) "Scan the clip or paste a script to get music ideas." else "No clear mood. Paste a script for better matches.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Music that fits (tap to search)", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    moods.forEach { m -> AssistChip(onClick = { onMusic(m.musicQuery) }, label = { Text("${m.mood.label} · ${m.mood.bpm.first}–${m.mood.bpm.last} BPM") }) }
                }
                Text(moods.first().reasons.take(3).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            if (slots.isNotEmpty()) {
                Text("B-roll spots", style = MaterialTheme.typography.titleSmall)
                slots.take(8).forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.startUs / 1_000_000}s · ${s.query}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onStock(s.query, clip.startUs + s.startUs, s.endUs - s.startUs) }) { Text("Stock clips") }
                    }
                }
                Button(onClick = { vm.markBroll(clip.id, slots); onDismiss() }) { Text("Mark ${slots.size} B-roll spots") }
                Text("Each mark carries the search words. Drop your own footage or a downloaded clip on an upper lane there.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
