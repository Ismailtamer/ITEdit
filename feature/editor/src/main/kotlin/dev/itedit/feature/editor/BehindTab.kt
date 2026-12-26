package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.BehindMode
import dev.itedit.core.project.BehindSubject
import dev.itedit.core.timeline.TrackKind

/**
 * "Behind" tab for titles and captions: pick a thing in the picture under the text (mountain, sun, person...) and the
 * letters go behind it. The picture is the main-track clip at the playhead; the object is found on the phone and
 * followed through that clip, so it works on photos and video.
 */
@Composable
internal fun BehindTab(vm: EditorViewModel, behind: BehindSubject?, titles: Boolean = false, onChange: (BehindSubject?) -> Unit) {
    val state by vm.state.collectAsState()
    val busy by vm.cutoutBusy.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val base = state.document?.timeline?.tracks?.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull { state.playheadUs in it }
    val media = base?.let { state.playable?.mediaById(it.mediaId) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val progress = busy
        if (progress != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.padding(4.dp))
                Text("Finding it in every frame… $progress%", Modifier.padding(top = 12.dp))
            }
        } else if (base == null || media == null) {
            Text("Move the playhead over the picture or video the text sits on, then pick the thing it should go behind.", style = MaterialTheme.typography.bodySmall)
        } else if (behind == null || picking) {
            Text(
                "Draw a line around the thing the text should go behind (a mountain, the sun, a person), or tap it. It is found on your phone, " +
                    "free and offline, and followed through the clip.",
                style = MaterialTheme.typography.bodySmall,
            )
            PickFrame(media, base.sourceAt(state.playheadUs)) { prompt, sens ->
                picking = false
                vm.pickBehind(base, media, base.sourceAt(state.playheadUs), prompt, sens) { onChange(it) }
            }
        } else {
            val modes = if (titles) BehindMode.entries else listOf(BehindMode.HIDE, BehindMode.INSIDE)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in modes) FilterChip(
                    selected = behind.mode == m, onClick = { onChange(behind.copy(mode = m)) },
                    label = { Text(when (m) { BehindMode.HIDE -> "Behind"; BehindMode.INSIDE -> "Inside"; BehindMode.FILL -> "Fill"; BehindMode.WRAP -> "Wrap around" }) },
                )
            }
            Text(
                when (behind.mode) {
                    BehindMode.HIDE -> "The text goes behind the object you picked."
                    BehindMode.INSIDE -> "The text shows only on the object you picked."
                    BehindMode.FILL -> "The text is repeated in mixed sizes to fill the object and curves round it, following its depth, folds, light and shade. Its position is set by the object."
                    BehindMode.WRAP -> "The words flow around the object and turn to follow its edge. Its position is set by the object; use Size to fit more."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (behind.mode == BehindMode.FILL) {
                StyleSlider("Curve round the object", behind.bend, 0f..1f) { onChange(behind.copy(bend = it)) }
                StyleSlider("Follow depth and folds", behind.relief, 0f..1f) { onChange(behind.copy(relief = it)) }
                StyleSlider("Light and shade", behind.shade, 0f..1f) { onChange(behind.copy(shade = it)) }
            }
            if (behind.mode == BehindMode.WRAP) StyleSlider("Hug the outline", behind.bend, 0f..1f) { onChange(behind.copy(bend = it)) }
            StyleSlider("Edge softness", behind.softness, 0f..1f) { onChange(behind.copy(softness = it)) }
            StyleSlider("Shrink  ◂  ▸  Grow", behind.grow, -1f..1f) { onChange(behind.copy(grow = it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picking = true }) { Text("Pick another") }
                OutlinedButton(onClick = { onChange(null) }) { Text("Text on top again") }
            }
        }
    }
}
