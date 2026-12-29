package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ObjectSelect
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.timeline.TrackKind

/**
 * One-tap Shorts: pick a length and how many, review the moments found (play, untick, rename, move the edges by a
 * sentence), then make each one its own 9:16 project. The main button stays pinned at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShortsSheet(vm: EditorViewModel, doc: ProjectDocument, onMakeCaptions: () -> Unit, onDismiss: () -> Unit) {
    val c = vm.shorts
    val state by c.state.collectAsState()
    var seconds by rememberSaveable { mutableIntStateOf(45) }
    var count by rememberSaveable { mutableIntStateOf(5) }
    var useAi by rememberSaveable { mutableStateOf(true) }
    var follow by rememberSaveable { mutableStateOf(true) }
    var objectOpen by rememberSaveable { mutableStateOf(false) }
    var objectPrompt by remember { mutableStateOf<ObjectSelect.Prompt?>(null) }
    val tam by vm.edgeTam.state.collectAsState()
    val hasWords = c.hasWords(doc)
    DisposableEffect(Unit) { onDispose { c.reset() } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Shorts from this video", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.heightIn(max = 420.dp).weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val s = state) {
                    is ShortsController.State.Working -> {
                        Text(s.label, style = MaterialTheme.typography.bodyMedium)
                        if (s.percent in 0..100) LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is ShortsController.State.Found -> {
                        Text(s.note, style = MaterialTheme.typography.bodySmall)
                        s.items.forEachIndexed { i, item ->
                            val m = item.moment
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = item.picked, onCheckedChange = { c.toggle(i) })
                                        OutlinedTextField(
                                            value = m.title, onValueChange = { c.rename(i, it) }, singleLine = true,
                                            modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions.Default,
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${clock(m.startUs)} to ${clock(m.endUs)} (${m.durationUs / 1_000_000} s)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                        TextButton({ c.startOf(i)?.let(vm::seekTo) }) { Text("Play from here") }
                                    }
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        OutlinedButton({ c.nudge(i, false, -1) }) { Text("Start earlier") }
                                        OutlinedButton({ c.nudge(i, false, 1) }) { Text("Start later") }
                                        OutlinedButton({ c.nudge(i, true, -1) }) { Text("End earlier") }
                                        OutlinedButton({ c.nudge(i, true, 1) }) { Text("End later") }
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Follow the subject in each Short", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(follow, { follow = it })
                        }
                        // Faces stay the default; this follows an object the user taps instead (same spot at the start of each Short).
                        val first = s.items.firstOrNull { it.picked }?.moment?.startUs
                        // A tap belongs to the picture it was made on: a different first moment means choosing again.
                        androidx.compose.runtime.LaunchedEffect(first) { objectPrompt = null }
                        val clip = first?.let { t -> doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull { t in it } }
                        val pickMedia = clip?.let { doc.mediaById(it.mediaId) }?.takeIf { it.kind == dev.itedit.core.project.MediaKind.VIDEO && it.bundledPath == null }
                        if (follow && clip != null && pickMedia != null) {
                            FilterChip(selected = objectOpen, onClick = { objectOpen = !objectOpen; if (!objectOpen) objectPrompt = null }, label = { Text("Follow a chosen object instead of faces") })
                            if (objectOpen) when (val m = tam) {
                                EdgeTamController.State.Missing -> {
                                    Text("Needs the EdgeTAM model once (about ${dev.itedit.core.media.EdgeTam.APPROX_MB} MB).", style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = vm.edgeTam::download) { Text("Download EdgeTAM model") }
                                }
                                is EdgeTamController.State.Downloading -> ProgressLine("Downloading EdgeTAM model", m.percent.takeIf { it >= 0 })
                                EdgeTamController.State.Ready -> {
                                    Text(
                                        if (objectPrompt == null) "Tap the object on the first Short's opening picture. Each Short uses the same spot at its start, so this suits a subject that stays about where it is."
                                        else "Object chosen. Tap again to change it.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    PickFrame(pickMedia, clip.sourceAt(first ?: 0L)) { prompt, _ -> objectPrompt = prompt }
                                }
                            }
                        }
                    }
                    is ShortsController.State.Made -> Text("Made ${s.count} Shorts. Open them from the home screen. This project was not changed.")
                    else -> {
                        if (s is ShortsController.State.Failed) Text(s.message, color = MaterialTheme.colorScheme.error)
                        Text(
                            "Finds complete moments that start and end on whole sentences, then makes each one its own vertical project with your captions and a title. This project stays as it is.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!hasWords) Text("No words yet. Make auto captions first.", style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30, 45, 60).forEach { v -> FilterChip(seconds == v, { seconds = v }, label = { Text("about $v s") }) }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 5, 8).forEach { v -> FilterChip(count == v, { count = v }, label = { Text("up to $v") }) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Use AI to pick moments and titles", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(useAi, { useAi = it })
                        }
                    }
                }
            }
            when (val s = state) {
                is ShortsController.State.Working -> OutlinedButton({ c.cancel() }, Modifier.fillMaxWidth()) { Text("Cancel") }
                is ShortsController.State.Found -> {
                    val n = s.items.count { it.picked }
                    Button({ c.make(follow, objectPrompt.takeIf { objectOpen && follow }) }, enabled = n > 0, modifier = Modifier.fillMaxWidth()) { Text(if (n == 0) "Tick a moment" else "Make $n Shorts") }
                }
                is ShortsController.State.Made -> Button(onDismiss, Modifier.fillMaxWidth()) { Text("Done") }
                else -> Button(
                    onClick = { if (hasWords) c.find(seconds, count, useAi) else { onDismiss(); onMakeCaptions() } },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hasWords) "Find moments" else "Make auto captions") }
            }
        }
    }
}

private fun clock(us: Long): String {
    val s = us / 1_000_000
    return "${s / 60}:${"%02d".format(s % 60)}"
}
