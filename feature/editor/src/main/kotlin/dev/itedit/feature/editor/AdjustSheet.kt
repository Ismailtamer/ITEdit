package dev.itedit.feature.editor

import dev.itedit.core.timeline.BlendMode
import dev.itedit.core.timeline.TrackKind
import androidx.compose.foundation.horizontalScroll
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
import dev.itedit.core.timeline.Bezier
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.PropGroup
import dev.itedit.core.timeline.animated
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Prop
import kotlin.math.abs

private val LABELS = mapOf(
    Prop.X to "Position X", Prop.Y to "Position Y", Prop.SCALE to "Scale",
    Prop.ROTATION to "Rotation", Prop.OPACITY to "Opacity", Prop.VOLUME to "Volume",
    Prop.BRIGHTNESS to "Brightness", Prop.CONTRAST to "Contrast", Prop.SATURATION to "Saturation",
    Prop.TEMPERATURE to "Temperature", Prop.MASK_X to "Mask X", Prop.MASK_Y to "Mask Y",
    Prop.MASK_WIDTH to "Mask width", Prop.MASK_HEIGHT to "Mask height", Prop.MASK_ROTATION to "Mask rotate",
    Prop.MASK_FEATHER to "Feather",
)

private val SECTIONS = listOf(PropGroup.TRANSFORM to "Transform", PropGroup.COLOR to "Color", PropGroup.MASK to "Mask")

private fun format(prop: Prop, v: Float): String = when (prop) {
    Prop.ROTATION, Prop.MASK_ROTATION -> "${v.toInt()}°"
    Prop.SCALE, Prop.OPACITY, Prop.VOLUME, Prop.MASK_FEATHER -> "${(v * 100).toInt()}%"
    else -> "%.2f".format(v)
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
                FilterChip(selected = clip.props.fit == Fit.FIT, onClick = { vm.setClipFit(clip.id, Fit.FIT) }, label = { Text("Fit") })
                FilterChip(selected = clip.props.fit == Fit.FILL, onClick = { vm.setClipFit(clip.id, Fit.FILL) }, label = { Text("Fill") })
            }
            CropSection(vm, clip, doc.mediaById(clip.mediaId), sourceUs)
            if (doc.timeline.tracks.any { t -> t.kind == TrackKind.OVERLAY && t.clips.any { it.id == clip.id } }) {
                Text("Blend", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    BlendMode.entries.forEach { m ->
                        FilterChip(selected = clip.blend == m, onClick = { vm.setClipBlend(clip.id, m) }, label = { Text(m.label) })
                    }
                }
            }
            // Mask keyframes only make sense once the clip has a mask (Mask panel).
            for ((group, title) in SECTIONS.filter { it.first != PropGroup.MASK || clip.mask != null }) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                for (prop in group.props) {
                    val animated = clip.animated(prop)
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
                        var editCurve by remember(clip.id, prop) { mutableStateOf(false) }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(start = 8.dp).horizontalScroll(rememberScrollState()),
                        ) {
                            for (e in Easing.entries) {
                                FilterChip(
                                    selected = keyHere.curve == null && keyHere.easing == e,
                                    onClick = { vm.setClipEasing(clip.id, prop, e) },
                                    label = { Text(e.name.lowercase().replace('_', ' '), fontSize = 11.sp) },
                                )
                            }
                            FilterChip(
                                selected = keyHere.curve != null || editCurve,
                                onClick = { editCurve = !editCurve },
                                label = { Text("curve…", fontSize = 11.sp) },
                            )
                        }
                        if (editCurve) {
                            CurveEditor(
                                curve = keyHere.curve ?: Bezier.of(if (keyHere.easing == Easing.HOLD) Easing.LINEAR else keyHere.easing),
                                onCommit = { vm.setClipCurve(clip.id, prop, it) },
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
            // Tap to type an exact value (N-31), in the units shown.
            TypeInValue(format(prop, value)) { typed ->
                val v = when (prop) {
                    Prop.SCALE, Prop.OPACITY, Prop.VOLUME, Prop.MASK_FEATHER -> typed / 100f
                    else -> typed
                }.coerceIn(prop.min, prop.max)
                onDrag(v); onDragEnd()
            }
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
