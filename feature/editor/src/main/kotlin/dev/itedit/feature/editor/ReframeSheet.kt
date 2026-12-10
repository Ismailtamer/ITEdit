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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.Reframe

/**
 * Auto-reframe (P3-03): pick the new frame shape, and the phone follows the subject in each video. The result is
 * a zoom plus position keyframes on the clip, so it can be tweaked, re-run or reset like any other keyframes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReframeSheet(vm: EditorViewModel, current: AspectRatio, selectedVideoClipId: String?, onDismiss: () -> Unit) {
    val progress by vm.reframeProgress.collectAsStateWithLifecycle()
    var target by rememberSaveable { mutableStateOf(if (current == AspectRatio.LANDSCAPE_16_9) AspectRatio.PORTRAIT_9_16 else current) }
    var smoothing by rememberSaveable { mutableStateOf(Reframe.Smoothing.STEADY) }
    var onlySelected by rememberSaveable { mutableStateOf(selectedVideoClipId != null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Auto-reframe", style = MaterialTheme.typography.titleLarge)
            Text(
                "Runs on this phone. Fills the new shape and follows faces (or movement) with position keyframes you can edit.",
                style = MaterialTheme.typography.bodySmall,
            )
            val p = progress
            if (p != null) {
                Text(p)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = vm::cancelReframe, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                return@Column
            }
            Text("New shape", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AspectRatio.entries.forEach { a -> FilterChip(selected = target == a, onClick = { target = a }, label = { Text(a.label) }) }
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
            Button(
                onClick = { vm.autoReframe(target, selectedVideoClipId?.takeIf { onlySelected }, smoothing) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Reframe to ${target.label}") }
        }
    }
}
