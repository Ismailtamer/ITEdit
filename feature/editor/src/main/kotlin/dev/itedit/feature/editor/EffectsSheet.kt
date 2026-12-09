package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EffectKind
import kotlin.math.roundToInt

/** Effects panel (P2-10): tap an effect to toggle it, then set its strength. Effects stack in the order added. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EffectsSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Effects", style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (kind in EffectKind.entries) {
                    val on = clip.effects.any { it.kind == kind }
                    FilterChip(
                        selected = on,
                        onClick = { vm.setClipEffect(clip.id, kind, if (on) null else 0.6f) },
                        label = { Text(kind.label) },
                    )
                }
            }
            for (e in clip.effects) {
                var drag by remember(clip.id, e) { mutableFloatStateOf(e.intensity) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.kind.label, Modifier.width(96.dp))
                    Slider(
                        value = drag,
                        onValueChange = { drag = it },
                        onValueChangeFinished = { vm.setClipEffect(clip.id, e.kind, drag) },
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(drag * 100).roundToInt()}", Modifier.width(40.dp).padding(start = 8.dp))
                }
            }
        }
    }
}
