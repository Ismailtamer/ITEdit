package dev.itedit.feature.editor

import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** True while playback has run for a moment with focus mode on: the controls fade so the video stands alone. */
@Composable
internal fun rememberFocusHidden(enabled: Boolean, playing: Boolean, blocked: Boolean): Boolean {
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, playing, blocked) {
        if (enabled && playing && !blocked) { delay(1500); hidden = true } else hidden = false
    }
    return hidden
}

/**
 * Fades this content out while [hidden] (and ignores touches meanwhile). Stopping playback, which a tap on the
 * video does, brings it back. With the phone's animations off it switches without a fade.
 */
@Composable
internal fun Modifier.focusFade(hidden: Boolean): Modifier {
    val resolver = LocalContext.current.contentResolver
    val animated = remember(hidden) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val alpha by animateFloatAsState(if (hidden) 0.08f else 1f, if (animated) tween(if (hidden) 400 else 150) else snap(), label = "focus")
    return graphicsLayer { this.alpha = alpha }.pointerInput(hidden) {
        if (hidden) awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

/** The two editor switches: suggested tools and focus mode. */
@Composable
internal fun EditorSettingsDialog(vm: EditorViewModel, adaptive: Boolean, focus: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editor") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingRow("Suggested tools", "Tap a clip, caption or song and its three most useful tools come first.", adaptive, vm::setAdaptiveTools)
                SettingRow("Focus mode", "Controls fade while the video plays. Tap the video to pause and bring them back.", focus, vm::setFocusMode)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SettingRow(title: String, hint: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(hint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        Switch(on, set)
    }
}
