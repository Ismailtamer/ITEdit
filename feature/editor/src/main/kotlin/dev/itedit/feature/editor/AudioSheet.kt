package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.Clip
import kotlin.math.roundToInt

/** Audio panel (P2-07): fade in/out, 3-band EQ with presets, auto-ducking under the main video's sound, clean voice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioSheet(vm: EditorViewModel, clip: Clip, canDuck: Boolean, onDismiss: () -> Unit) {
    val fx = clip.audio
    val set = { f: AudioFx -> vm.setClipAudioFx(clip.id, f) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Audio", style = MaterialTheme.typography.titleLarge)
            FadeRow("Fade in", fx.fadeInUs) { set(fx.copy(fadeInUs = it)) }
            FadeRow("Fade out", fx.fadeOutUs) { set(fx.copy(fadeOutUs = it)) }
            Text("Equalizer", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioFx.EQ_PRESETS.forEach { (name, g) ->
                    val selected = fx.lowDb == g.first && fx.midDb == g.second && fx.highDb == g.third
                    FilterChip(
                        selected = selected,
                        onClick = { set(fx.copy(lowDb = g.first, midDb = g.second, highDb = g.third)) },
                        label = { Text(name) },
                    )
                }
            }
            EqSlider("Bass", fx.lowDb, clip.id) { set(fx.copy(lowDb = it)) }
            EqSlider("Mid", fx.midDb, clip.id) { set(fx.copy(midDb = it)) }
            EqSlider("Treble", fx.highDb, clip.id) { set(fx.copy(highDb = it)) }
            PanSlider(fx.pan, clip.id) { set(fx.copy(pan = it)) }
            if (canDuck) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-duck")
                        Text(
                            "Lower this clip while the main video has sound",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(checked = fx.duck, onCheckedChange = { set(fx.copy(duck = it)) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Clean voice")
                    Text(
                        "Cuts rumble and softens hiss and room noise between words",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = fx.cleanVoice, onCheckedChange = { set(fx.copy(cleanVoice = it)) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Compressor")
                    Text("Evens out loud and quiet words so speech stays clear", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = fx.compress, onCheckedChange = { set(fx.copy(compress = it)) })
            }
        }
    }
}

@Composable
private fun FadeRow(label: String, valueUs: Long, onPick: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.width(72.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AudioFx.FADES.forEach { us ->
                FilterChip(
                    selected = valueUs == us,
                    onClick = { onPick(us) },
                    label = { Text(if (us == 0L) "Off" else "%.1fs".format(us / 1_000_000f)) },
                )
            }
        }
    }
}

@Composable
private fun PanSlider(pan: Float, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, pan) { mutableFloatStateOf(pan) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Pan", Modifier.width(56.dp))
        Slider(
            value = drag,
            onValueChange = { drag = (it * 10).roundToInt() / 10f },
            onValueChangeFinished = { onCommit(drag) },
            valueRange = -1f..1f,
            modifier = Modifier.weight(1f),
        )
        val pct = (drag * 100).roundToInt()
        Text(if (pct == 0) "Centre" else if (pct < 0) "L ${-pct}" else "R $pct", Modifier.width(56.dp))
    }
}

@Composable
private fun EqSlider(label: String, db: Float, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, db) { mutableFloatStateOf(db) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(56.dp))
        Slider(
            value = drag,
            onValueChange = { drag = it.roundToInt().toFloat() },
            onValueChangeFinished = { onCommit(drag) },
            valueRange = -AudioFx.MAX_DB..AudioFx.MAX_DB,
            modifier = Modifier.weight(1f),
        )
        Text("%+d dB".format(drag.roundToInt()), Modifier.width(56.dp))
    }
}
