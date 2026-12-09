package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Prop
import kotlin.math.abs

private val LABELS = mapOf(
    Prop.X to "Position X", Prop.Y to "Position Y", Prop.SCALE to "Scale",
    Prop.ROTATION to "Rotation", Prop.OPACITY to "Opacity", Prop.VOLUME to "Volume",
)

private fun format(prop: Prop, v: Float): String = when (prop) {
    Prop.ROTATION -> "${v.toInt()}°"
    Prop.SCALE, Prop.OPACITY, Prop.VOLUME -> "${(v * 100).toInt()}%"
    Prop.X, Prop.Y -> "%.2f".format(v)
}

/**
 * Clip "Adjust" panel (P2-02): every property at the playhead, a keyframe diamond per row (◆ = keyframe here,
 * ◇ = add one), easing for the keyframe under the playhead, fit/fill and reset. One slider drag = one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdjustSheet(vm: EditorViewModel, doc: ProjectDocument, clip: Clip, playheadUs: Long, onDismiss: () -> Unit) {
    val sourceUs = clip.sourceAt(playheadUs)
    val halfFrame = doc.timeline.frameRate.timeOfFrame(1) / 2
    val props = clip.props

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Adjust", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.resetClipProps(clip.id) }) { Text("Reset") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = props.fit == Fit.FIT, onClick = { vm.setClipFit(clip.id, Fit.FIT) }, label = { Text("Fit") })
                FilterChip(selected = props.fit == Fit.FILL, onClick = { vm.setClipFit(clip.id, Fit.FILL) }, label = { Text("Fill") })
            }
            CropSection(vm, clip, doc.mediaById(clip.mediaId))
            for (prop in Prop.entries) {
                val animated = props.get(prop)
                val keyHere = animated.keys.firstOrNull { abs(it.sourceUs - sourceUs) <= halfFrame }
                PropRow(
                    label = LABELS.getValue(prop),
                    prop = prop,
                    value = animated.at(sourceUs),
                    hasKeyframes = animated.isAnimated,
                    keyHere = keyHere != null,
                    onDrag = { v -> vm.previewClipProp(clip.id, prop, v) },
                    onDragEnd = vm::commitClipPropDrag,
                    onToggleKey = { vm.toggleClipKeyframe(clip.id, prop) },
                )
                if (keyHere != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 8.dp)) {
                        for (e in Easing.entries) {
                            FilterChip(
                                selected = keyHere.easing == e,
                                onClick = { vm.setClipEasing(clip.id, prop, e) },
                                label = { Text(e.name.lowercase().replace('_', ' '), fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PropRow(
    label: String,
    prop: Prop,
    value: Float,
    hasKeyframes: Boolean,
    keyHere: Boolean,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onToggleKey: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(96.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(format(prop, value), style = MaterialTheme.typography.labelSmall)
        }
        Slider(
            value = value.coerceIn(prop.min, prop.max),
            onValueChange = { dragging = true; onDrag(it) },
            onValueChangeFinished = { if (dragging) onDragEnd(); dragging = false },
            valueRange = prop.min..prop.max,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onToggleKey) {
            Text(if (keyHere) "◆" else "◇", fontSize = 20.sp, color = if (hasKeyframes) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
