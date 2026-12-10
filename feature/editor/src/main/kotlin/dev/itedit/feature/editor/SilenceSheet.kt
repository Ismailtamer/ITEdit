package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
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
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.Silences
import dev.itedit.core.timeline.TrackKind
import kotlin.math.roundToInt

/**
 * Remove silences (P3-03): quiet stretches on the main track, found on the phone from the waveforms. Every cut
 * is a suggestion with its own tick; the chosen ones are cut and closed up in one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SilenceSheet(
    vm: EditorViewModel,
    doc: ProjectDocument,
    playable: ProjectDocument,
    waveforms: WaveformCache,
    /** Bumps when a waveform finishes loading, so the list refreshes. */
    version: Int,
    onDismiss: () -> Unit,
) {
    var thresholdDb by rememberSaveable { mutableStateOf(-40f) }
    var minMs by rememberSaveable { mutableStateOf(700) }
    val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips.orEmpty()
    val loading = main.count { c -> playable.mediaById(c.mediaId)?.let { it.audioSampleRate > 0 && waveforms.get(it) == null } == true }
    val cuts = remember(doc.timeline, thresholdDb, minMs, version) {
        Silences.find(doc.timeline, { c -> playable.mediaById(c.mediaId)?.let(waveforms::get) }, Silences.Settings(thresholdDb, minMs * 1_000L))
    }
    val picked = remember(cuts) { mutableStateListOf<Silences.Cut>().apply { addAll(cuts) } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Remove silences", style = MaterialTheme.typography.titleLarge)
            Text("Runs on this phone. Untick any pause you want to keep.", style = MaterialTheme.typography.bodySmall)
            Text("Quieter than ${thresholdDb.roundToInt()} dB", style = MaterialTheme.typography.labelLarge)
            Slider(thresholdDb, { thresholdDb = it }, valueRange = -55f..-25f)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(400, 700, 1000, 1500).forEach { ms ->
                    FilterChip(selected = minMs == ms, onClick = { minMs = ms }, label = { Text("Longer than ${ms / 1000f} s") })
                }
            }
            if (loading > 0) Text("Reading sound of $loading clips…", style = MaterialTheme.typography.bodySmall)
            if (cuts.isEmpty() && loading == 0) Text("No pauses found with these settings.")
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(cuts, key = { it.startUs }) { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c in picked, { on -> if (on) picked += c else picked -= c })
                        Text("${formatTime(c.startUs)} – ${formatTime(c.endUs)}  (${"%.1f".format(c.durationUs / 1e6)} s)")
                    }
                }
            }
            val saved = picked.sumOf { it.durationUs } / 1e6
            Button(
                onClick = { vm.cutSilences(picked.toList()); onDismiss() },
                enabled = picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Cut ${picked.size} pauses (${"%.1f".format(saved)} s shorter)") }
        }
    }
}
