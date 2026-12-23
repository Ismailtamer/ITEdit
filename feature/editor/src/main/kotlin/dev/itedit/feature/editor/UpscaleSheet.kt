package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ClipProcess
import dev.itedit.core.project.UpscaleTarget
import dev.itedit.core.project.Upscaling

/** Upscale a photo or video clip to HD or UHD (N-27). Fast sharpens with FFmpeg; AI rebuilds detail on the phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpscaleSheet(video: Boolean, onPick: (ClipProcess, UpscaleTarget) -> Unit, onDismiss: () -> Unit) {
    var target by remember { mutableStateOf(UpscaleTarget.HD) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Upscale", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UpscaleTarget.entries.forEach { t ->
                    FilterChip(selected = t == target, onClick = { target = t }, label = { Text(t.label) })
                }
            }
            Button({ onPick(ClipProcess.UPSCALE_FAST, target); onDismiss() }, Modifier.fillMaxWidth()) { Text("Fast: sharp and quick") }
            OutlinedButton({ onPick(ClipProcess.UPSCALE_AI, target); onDismiss() }, Modifier.fillMaxWidth()) { Text("AI: more detail, faces stay true") }
            Text(
                if (video) {
                    "AI works frame by frame, so it takes minutes: clips up to ${Upscaling.maxAiVideoUs(target) / 1_000_000} s at ${target.label}. " +
                        "Fast has no limit. Undo restores the original."
                } else {
                    "AI downloads a small model (about 8 MB) the first time, then works offline. Undo restores the original."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
