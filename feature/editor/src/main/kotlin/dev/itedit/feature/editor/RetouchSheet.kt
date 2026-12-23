package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip

/**
 * Face retouch (N-44): finds the face on the playhead frame on the device, then slim face, eyes, lips, blush and teeth
 * are live sliders (the player above shows the result). One face position is used for the whole clip.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RetouchSheet(vm: EditorViewModel, clip: Clip, media: MediaRef, sourceUs: Long, onDismiss: () -> Unit) {
    val busy by vm.retouchBusy.collectAsState()
    val r = clip.retouch
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Retouch face", style = MaterialTheme.typography.titleLarge)
            if (r == null) {
                Text(
                    "Finds the face on the frame at the playhead, on your phone, free and offline. Then slim the face, enlarge the eyes, " +
                        "tint the lips, add blush and whiten teeth. Works for one upright face that stays roughly in place. Eye contact fixes a steady look away from the lens (reading a script); it moves each iris to the middle of the eye.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                RetouchSlider("Slim face", r.slim) { vm.setRetouch(clip.id, r.copy(slim = it)) }
                RetouchSlider("Bigger eyes", r.eyes) { vm.setRetouch(clip.id, r.copy(eyes = it)) }
                RetouchSlider("Lip colour", r.lips) { vm.setRetouch(clip.id, r.copy(lips = it)) }
                RetouchSlider("Blush", r.blush) { vm.setRetouch(clip.id, r.copy(blush = it)) }
                if (r.face.sockLx >= 0f) RetouchSlider("Eye contact", r.gaze) { vm.setRetouch(clip.id, r.copy(gaze = it)) }
                RetouchSlider("Whiten teeth", r.teeth) { vm.setRetouch(clip.id, r.copy(teeth = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
                else Button(onClick = { vm.findFace(clip, media, sourceUs) }) { Text(if (r == null) "Find face" else "Find face again") }
                if (r != null) TextButton(onClick = { vm.setRetouch(clip.id, null); onDismiss() }) { Text("Remove retouch") }
            }
        }
    }
}

@Composable
private fun RetouchSlider(label: String, value: Float, onCommit: (Float) -> Unit) {
    var drag by remember(value) { mutableFloatStateOf(value) }
    Text(label, style = MaterialTheme.typography.labelMedium)
    Slider(drag, { drag = it }, onValueChangeFinished = { onCommit(drag) }, valueRange = 0f..1f)
}
