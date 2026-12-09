package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind

/** Transition panel (P2-11): style and length of the transition from the selected clip into the next one. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TransitionSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val current = clip.transitionOut
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Transition to next clip", style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = current == null, onClick = { vm.setClipTransition(clip.id, null) }, label = { Text("None") })
                for (k in TransitionKind.entries) {
                    FilterChip(
                        selected = current?.kind == k,
                        onClick = { vm.setClipTransition(clip.id, Transition(k, current?.durationUs ?: 500_000)) },
                        label = { Text(k.label) },
                    )
                }
            }
            if (current != null) {
                Text("Length", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in Transition.DURATIONS) {
                        FilterChip(
                            selected = current.durationUs == d,
                            onClick = { vm.setClipTransition(clip.id, current.copy(durationUs = d)) },
                            label = { Text("%.1f s".format(d / 1_000_000.0)) },
                        )
                    }
                }
            }
        }
    }
}
