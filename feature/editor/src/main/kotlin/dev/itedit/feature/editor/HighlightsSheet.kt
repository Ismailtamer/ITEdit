package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.Highlights
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.timeline.TrackKind

/**
 * Auto highlights: keeps the loudest, liveliest stretches of the main track up to a target length and cuts the rest
 * in one undo step. Runs on the phone from the waveforms.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HighlightsSheet(
    vm: EditorViewModel,
    doc: ProjectDocument,
    playable: ProjectDocument,
    waveforms: WaveformCache,
    /** Bumps when a waveform finishes loading, so the result refreshes. */
    version: Int,
    onDismiss: () -> Unit,
) {
    var targetS by rememberSaveable { mutableIntStateOf(60) }
    val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips.orEmpty()
    val loading = main.count { c -> playable.mediaById(c.mediaId)?.let { it.audioSampleRate > 0 && waveforms.get(it) == null } == true }
    val cuts = remember(doc.timeline, targetS, version) {
        Highlights.removals(doc.timeline, { c -> playable.mediaById(c.mediaId)?.let(waveforms::get) }, targetS * 1_000_000L)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Auto highlights", style = MaterialTheme.typography.titleLarge)
            Text(
                "Keeps the loudest, liveliest parts of your footage (speech, laughs, cheers, impacts) and cuts the rest. Undo brings it all back.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120, 180).forEach { s ->
                    FilterChip(selected = targetS == s, onClick = { targetS = s }, label = { Text(if (s < 60) "$s s" else "${s / 60} min") })
                }
            }
            if (loading > 0) Text("Reading sound of $loading clips…", style = MaterialTheme.typography.bodySmall)
            if (cuts.isEmpty() && loading == 0) Text("The footage is already about this short, or has no sound to rank.")
            val removed = cuts.sumOf { it.durationUs } / 1e6
            Button(
                onClick = { vm.cutSilences(cuts); onDismiss() },
                enabled = cuts.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Keep best parts (cut ${"%.0f".format(removed)} s)") }
        }
    }
}
