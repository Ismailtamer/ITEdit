package dev.itedit.feature.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Crop
import kotlin.math.roundToInt

private val RATIOS = listOf("1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16f, "16:9" to 16f / 9f, "4:3" to 4f / 3f, "3:4" to 0.75f)

/** Crop controls in the Adjust panel (P2-05): ratio presets (centered) and per-side sliders. */
@Composable
internal fun CropSection(vm: EditorViewModel, clip: Clip, media: MediaRef?, sourceUs: Long) {
    val crop = clip.props.crop
    val sourceAspect = media?.let {
        val (w, h) = if (it.rotationDegrees % 180 != 0) it.height to it.width else it.width to it.height
        if (w > 0 && h > 0) w.toFloat() / h else null
    } ?: (16f / 9f)
    var onPicture by remember { mutableStateOf(false) }
    val state by vm.state.collectAsStateWithLifecycle()
    val playable = state.playable?.mediaById(clip.mediaId)
    if (onPicture && playable != null) CropEditor(vm, clip, playable, sourceUs, onDismiss = { onPicture = false })
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Crop", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (playable != null) TextButton(onClick = { onPicture = true }) { Text("Crop on picture") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = crop.isNone, onClick = { vm.setClipCrop(clip.id, Crop()) }, label = { Text("Original") })
            for ((name, ratio) in RATIOS) {
                val preset = Crop.centered(ratio, sourceAspect)
                FilterChip(selected = crop == preset, onClick = { vm.setClipCrop(clip.id, preset) }, label = { Text(name) })
            }
        }
        fun commit(l: Float = crop.left, t: Float = crop.top, r: Float = crop.right, b: Float = crop.bottom) =
            vm.setClipCrop(clip.id, Crop.clamped(l, t, r, b))
        CropSlider("Left", crop.left, clip.id) { commit(l = it) }
        CropSlider("Right", crop.right, clip.id) { commit(r = it) }
        CropSlider("Top", crop.top, clip.id) { commit(t = it) }
        CropSlider("Bottom", crop.bottom, clip.id) { commit(b = it) }
    }
}

@Composable
private fun CropSlider(label: String, value: Float, key: String, onCommit: (Float) -> Unit) {
    var drag by remember(key, value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp))
        Slider(
            value = drag,
            onValueChange = { drag = it },
            onValueChangeFinished = { onCommit(drag) },
            valueRange = 0f..Crop.MAX_SIDE,
            modifier = Modifier.weight(1f),
        )
        Text("${(drag * 100).roundToInt()}%", Modifier.width(48.dp).padding(start = 8.dp))
    }
}
