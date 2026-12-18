package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.AnimPhase
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipAnim

/** One-tap In / Out / Loop motion for a clip. Each preset is written as normal keyframes, so it stays editable. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AnimationSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Animate clip", style = MaterialTheme.typography.titleLarge)
            for ((phase, title) in listOf(AnimPhase.IN to "In", AnimPhase.OUT to "Out", AnimPhase.LOOP to "Loop")) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.setClipAnimation(clip.id, phase, null) }, label = { Text("None") })
                    for (a in ClipAnim.entries.filter { it.phase == phase }) {
                        AssistChip(onClick = { vm.setClipAnimation(clip.id, phase, a) }, label = { Text(a.label) })
                    }
                }
            }
            Text("Loop replaces other keyframes on size, rotation and position. Edit the result with the keyframe tools.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
