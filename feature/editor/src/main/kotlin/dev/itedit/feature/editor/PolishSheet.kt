package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.Polish
import dev.itedit.core.timeline.Clip

/**
 * One-tap Polish: evens out the sound (Clean audio + one loudness), lifts dull or dark colour and, if asked,
 * stabilizes. Each step is a tool the editor already has. The Polish button stays pinned at the bottom, colour can
 * be previewed live, and the whole run is one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PolishSheet(vm: EditorViewModel, clip: Clip, hasSound: Boolean, isVideo: Boolean, onDismiss: () -> Unit) {
    val ui by vm.polishUi.collectAsStateWithLifecycle()
    val job by ClipJobs.status.collectAsStateWithLifecycle()
    var sound by rememberSaveable { mutableStateOf(true) }
    var colour by rememberSaveable { mutableStateOf(true) }
    var steady by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(clip.id) { vm.polishAnalyse(clip.id) }
    val mine = ui.clipId == clip.id
    val running = mine && ui.stage != null
    val pick = Polish.Choice(sound = sound && hasSound, colour = colour && isVideo && ui.suggestion != null, steady = steady && isVideo)
    ModalBottomSheet(onDismissRequest = { vm.polishClose(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Polish", style = MaterialTheme.typography.titleMedium)
                Text("Fixes sound, colour and shake in one tap. One undo takes it all back.", style = MaterialTheme.typography.bodySmall)
                if (hasSound) StepRow("Sound", "Cuts hiss and rumble, then evens the volume to ${Polish.LOUDNESS_LUFS} LUFS", sound, !running) { sound = it }
                if (isVideo) {
                    val note = when {
                        !mine || ui.analysing -> "Checking the picture…"
                        ui.suggestion == null -> "Already looks balanced, nothing to change"
                        else -> "Brighter and fuller tones, a touch more colour"
                    }
                    StepRow("Colour", note, colour && ui.suggestion != null, !running && ui.suggestion != null) { colour = it }
                    if (ui.suggestion != null && colour) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Preview colour on the video", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = ui.previewing, onCheckedChange = { vm.polishPreview(it) }, enabled = !running)
                        }
                    }
                    StepRow("Steady", "Stabilizes shake. Slow: renders in the background, about as long as the clip", steady, !running) { steady = it }
                }
                if (running) {
                    val percent = (job as? ClipJobs.Status.Running)?.percent
                    Text("Working: ${ui.stage}${percent?.let { " $it%" } ?: ""}", style = MaterialTheme.typography.bodyMedium)
                    if (percent != null) LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            Button(
                onClick = { vm.polish(clip.id, pick); if (!pick.steady && !pick.sound) onDismiss() },
                enabled = pick.any && !running && !ui.analysing,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) { Text(if (running) "Polishing…" else "Polish") }
        }
    }
}

@Composable
private fun StepRow(title: String, note: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(note, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = on, onCheckedChange = onChange, enabled = enabled)
    }
}
