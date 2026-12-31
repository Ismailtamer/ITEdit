package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.itedit.core.media.GlTransitions
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind

/**
 * Transition panel (P2-11, N-34): the transition out of the selected clip (into the next one, or to black when
 * nothing follows), its head transition in from black when nothing comes before, and "apply to all cuts".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TransitionSheet(vm: EditorViewModel, clip: Clip, hasNext: Boolean, hasPrevious: Boolean, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (hasNext) "Transition to next clip" else "Tail: out to black", style = MaterialTheme.typography.titleLarge)
            TransitionPicker(clip.transitionOut) { vm.setClipTransition(clip.id, it) }
            if (hasNext) {
                OutlinedButton(onClick = { vm.setTransitionAllCuts(clip.id, clip.transitionOut) }) {
                    Text(if (clip.transitionOut == null) "Remove from all cuts" else "Apply to all cuts on this track")
                }
            }
            if (!hasPrevious) {
                Text("Head: in from black", style = MaterialTheme.typography.titleMedium)
                TransitionPicker(clip.transitionHead) { vm.setHeadTransition(clip.id, it) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransitionPicker(current: Transition?, onPick: (Transition?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = current == null, onClick = { onPick(null) }, label = { Text("None") })
        for (k in TransitionKind.entries) {
            if (k == TransitionKind.GL) continue
            FilterChip(
                selected = current?.kind == k,
                onClick = { onPick(Transition(k, current?.durationUs ?: 500_000)) },
                label = { Text(k.label) },
            )
        }
    }
    val context = LocalContext.current
    val shaders = remember { GlTransitions.ids(context) }
    if (shaders.isNotEmpty()) {
        Text("Shader transitions (dip to and from black)", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in shaders) {
                FilterChip(
                    selected = current?.kind == TransitionKind.GL && current.gl == id,
                    onClick = { onPick(Transition(TransitionKind.GL, current?.durationUs ?: 800_000, id)) },
                    label = { Text(GlTransitions.label(id)) },
                )
            }
        }
    }
    if (current != null) {
        Text("Length", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in Transition.DURATIONS) {
                FilterChip(
                    selected = current.durationUs == d,
                    onClick = { onPick(current.copy(durationUs = d)) },
                    label = { Text("%.1f s".format(d / 1_000_000.0)) },
                )
            }
        }
    }
}
