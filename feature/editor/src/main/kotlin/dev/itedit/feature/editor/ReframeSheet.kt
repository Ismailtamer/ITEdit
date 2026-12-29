package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.Reframe

/** The selected video clip's picture at the playhead, for choosing an object to follow. */
internal data class ReframePick(val media: MediaRef, val sourceUs: Long)

/**
 * Auto-reframe (P3-03): pick the new frame shape, and the phone follows the subject in each video. The result is
 * a zoom plus position keyframes on the clip, so it can be tweaked, re-run or reset like any other keyframes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReframeSheet(vm: EditorViewModel, current: AspectRatio, selectedVideoClipId: String?, pick: ReframePick?, onDismiss: () -> Unit) {
    val progress by vm.reframeProgress.collectAsStateWithLifecycle()
    var target by rememberSaveable { mutableStateOf(if (current == AspectRatio.LANDSCAPE_16_9 || current == AspectRatio.ORIGINAL) AspectRatio.PORTRAIT_9_16 else current) }
    var smoothing by rememberSaveable { mutableStateOf(Reframe.Smoothing.STEADY) }
    var onlySelected by rememberSaveable { mutableStateOf(selectedVideoClipId != null) }
    var followOpen by rememberSaveable { mutableStateOf(false) }
    var follow by remember { mutableStateOf<EditorViewModel.ReframeFollow?>(null) }
    val tam by vm.edgeTam.state.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Auto-reframe", style = MaterialTheme.typography.titleLarge)
            Text(
                "Runs on this phone. Fills the new shape and follows faces (or movement) with position keyframes you can edit.",
                style = MaterialTheme.typography.bodySmall,
            )
            val p = progress
            if (p != null) {
                ProgressLine(p.label, p.percent)
                OutlinedButton(onClick = vm::cancelReframe, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                return@Column
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New shape", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AspectRatio.entries.filter { it != AspectRatio.ORIGINAL }.forEach { a -> FilterChip(selected = target == a, onClick = { target = a }, label = { Text(a.label) }) }
            }
            Text("Camera", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Reframe.Smoothing.entries.forEach { s -> FilterChip(selected = smoothing == s, onClick = { smoothing = s }, label = { Text(s.label) }) }
            }
            if (selectedVideoClipId != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = onlySelected, onClick = { onlySelected = true }, label = { Text("Selected clip") })
                    FilterChip(selected = !onlySelected, onClick = { onlySelected = false }, label = { Text("All main-track videos") })
                }
            }
            if (pick != null && selectedVideoClipId != null && onlySelected) {
                FilterChip(selected = followOpen, onClick = { followOpen = !followOpen; if (!followOpen) follow = null }, label = { Text("Follow a chosen object") })
                if (followOpen) when (val m = tam) {
                    EdgeTamController.State.Missing -> {
                        Text("Pick any object (a bike, a pet, a person) and the frame follows it. Needs the EdgeTAM model once (about ${dev.itedit.core.media.EdgeTam.APPROX_MB} MB).", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = vm.edgeTam::download) { Text("Download EdgeTAM model") }
                    }
                    is EdgeTamController.State.Downloading -> ProgressLine("Downloading EdgeTAM model", m.percent.takeIf { it >= 0 })
                    EdgeTamController.State.Ready -> {
                        Text(
                            if (follow == null) "Tap the object on the picture, or draw a line around it." else "Object chosen. Tap again to change it.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        PickFrame(pick.media, pick.sourceUs) { prompt, _ -> follow = EditorViewModel.ReframeFollow(pick.sourceUs, prompt) }
                    }
                }
            }
            }
            Button(
                onClick = { vm.autoReframe(target, selectedVideoClipId?.takeIf { onlySelected }, smoothing, follow?.takeIf { followOpen && onlySelected }) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (follow != null && followOpen && onlySelected) "Reframe to ${target.label} and follow the object" else "Reframe to ${target.label}") }
        }
    }
}
