package dev.itedit.feature.editor

import androidx.compose.runtime.Composable
import dev.itedit.core.project.Echo

/** Controls of the ghost echo, shown under the Echo tiles: size, opacity, blur, offset and drift. */
@Composable
internal fun EchoControls(e: Echo, onLive: (Echo) -> Unit, onDone: () -> Unit) {
    if (!e.isOn) return
    Label("Echo")
    ValueSlider("Size", e.scale, 1f..5f, { "%.1fx".format(it) }, { onLive(e.copy(scale = it)) }, onDone)
    ValueSlider("Opacity", e.opacity, 0.05f..0.8f, ::percent, { onLive(e.copy(opacity = it)) }, onDone)
    ValueSlider("Blur", e.blur, 0f..0.3f, ::percent, { onLive(e.copy(blur = it)) }, onDone)
    ValueSlider("Left/right", e.dx, -1f..1f, ::percent, { onLive(e.copy(dx = it)) }, onDone)
    ValueSlider("Up/down", e.dy, -1f..1f, ::percent, { onLive(e.copy(dy = it)) }, onDone)
    ValueSlider("Drift", e.drift, 0f..1f, ::percent, { onLive(e.copy(drift = it)) }, onDone)
}
