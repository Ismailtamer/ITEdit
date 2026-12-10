package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.SpeedRamp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private fun label(f: Float) = if (f == f.roundToInt().toFloat()) "${f.roundToInt()}x" else "%.2gx".format(f)

/**
 * Clip speed panel (P2-03): preset chips, a log-scale slider (0.1x to 10x), ramp curves and keep-pitch.
 * The slider commits once on release, so one drag is one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeedSheet(vm: EditorViewModel, clip: Clip, onDismiss: () -> Unit) {
    val speed = clip.speed
    var drag by remember(clip.id, speed.factor) { mutableStateOf(log10(speed.factor)) }
    val shown = 10f.pow(drag)
    val set = { s: Speed -> vm.setClipSpeed(clip.id, s) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Speed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { set(Speed()) }) { Text("Reset") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in Speed.PRESETS) {
                    FilterChip(selected = speed.factor == p, onClick = { set(speed.copy(factor = p)) }, label = { Text(label(p)) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeInValue(label((shown * 100).roundToInt() / 100f), Modifier.padding(end = 8.dp)) {
                    set(speed.copy(factor = it.coerceIn(Speed.MIN, Speed.MAX)))
                }
                Slider(
                    value = drag,
                    onValueChange = { drag = it },
                    onValueChangeFinished = {
                        val f = ((10f.pow(drag) * 100).roundToInt() / 100f).coerceIn(Speed.MIN, Speed.MAX)
                        set(speed.copy(factor = f))
                    },
                    valueRange = log10(Speed.MIN)..log10(Speed.MAX),
                    modifier = Modifier.weight(1f),
                )
            }
            Text("Curve", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in SpeedRamp.entries) {
                    FilterChip(
                        selected = speed.ramp == r,
                        // A new curve stretches over the whole clip; picking the current one again re-fits it.
                        onClick = { set(speed.copy(ramp = r, rampStartUs = 0, rampEndUs = 0)) },
                        label = { Text(r.label) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep voice pitch", Modifier.weight(1f))
                Switch(checked = speed.keepPitch, onCheckedChange = { set(speed.copy(keepPitch = it)) })
            }
            Text(
                "Length ${"%.2f".format(clip.durationUs / 1_000_000.0)} s",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
