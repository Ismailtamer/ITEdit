package dev.itedit.feature.editor

import androidx.compose.runtime.Composable
import dev.itedit.core.project.Depth3D
import dev.itedit.core.project.TitleStyle

/** Controls of the 3D look, shown under the 3D tiles: tilt, turning, perspective and the extruded body. */
@Composable
internal fun DepthControls(d: Depth3D, onLive: (Depth3D) -> Unit, onSet: (Depth3D) -> Unit, onDone: () -> Unit) {
    Label("3D")
    val deg: (Float) -> String = { "${it.toInt()}°" }
    ValueSlider("Tilt up/down", d.tiltX, -80f..80f, deg, { onLive(d.copy(tiltX = it)) }, onDone, scale = 1f)
    ValueSlider("Tilt left/right", d.tiltY, -80f..80f, deg, { onLive(d.copy(tiltY = it)) }, onDone, scale = 1f)
    ValueSlider("Turn up/down", d.spinX, -240f..240f, { "${it.toInt()}°/s" }, { onLive(d.copy(spinX = it)) }, onDone, scale = 1f)
    ValueSlider("Turn sideways", d.spinY, -240f..240f, { "${it.toInt()}°/s" }, { onLive(d.copy(spinY = it)) }, onDone, scale = 1f)
    ValueSlider("Perspective", d.perspective, 0f..1f, ::percent, { onLive(d.copy(perspective = it)) }, onDone)
    ValueSlider("Depth", d.extrude, 0f..0.5f, ::percent, { onLive(d.copy(extrude = it)) }, onDone)
    if (d.extrude > 0f) {
        ValueSlider("Direction", d.extrudeAngle, 0f..360f, deg, { onLive(d.copy(extrudeAngle = it)) }, onDone, scale = 1f)
        ValueSlider("Back shade", d.shade, 0f..1f, ::percent, { onLive(d.copy(shade = it)) }, onDone)
        Swatches(TitleStyle.PALETTE, d.extrudeColor, false) { it?.let { c -> onSet(d.copy(extrudeColor = c)) } }
    }
}
