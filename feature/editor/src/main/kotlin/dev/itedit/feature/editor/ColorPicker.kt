package dev.itedit.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.Branding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

private const val OPAQUE = 0xFF000000.toInt()

/** Colours picked in the shared picker, newest first, kept for the session. */
object RecentColors {
    private val _colors = MutableStateFlow<List<Int>>(emptyList())
    val colors: StateFlow<List<Int>> = _colors
    fun add(color: Int) { _colors.value = (listOf(color or OPAQUE) + _colors.value.filter { it != (color or OPAQUE) }).take(12) }
}

/** The rainbow swatch that opens the shared colour picker; [onPick] gets an opaque ARGB colour. */
@Composable
internal fun PickerSwatch(current: Int?, size: Int = 30, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
            .border(1.dp, Color(0x55FFFFFF), CircleShape)
            .clickable { open = true },
    )
    if (open) ColorPickerDialog(current ?: OPAQUE.or(0xFFFFFF), { open = false }) { RecentColors.add(it); onPick(it) }
}

/** Hex, RGB and HSV entry plus recent colours. The one picker used wherever a colour is offered. */
@Composable
internal fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var color by remember { mutableStateOf(initial or OPAQUE) }
    var hex by remember { mutableStateOf(Branding.hex(color)) }
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
    // Dragging hue on a grey would lose it, so the hue is held separately.
    var hue by remember { mutableStateOf(hsv[0]) }
    fun set(c: Int) { color = c or OPAQUE; hex = Branding.hex(color) }
    val recents by RecentColors.colors.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick a colour") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(color)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(8.dp)))
                OutlinedTextField(
                    value = hex,
                    onValueChange = { hex = it; Branding.parseColor(it)?.let { c -> color = c or OPAQUE } },
                    label = { Text("#hex or R, G, B") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    isError = Branding.parseColor(hex) == null,
                )
                PickerSlider("Hue", hue, 0f..360f, "${hue.roundToInt()}°") { hue = it; set(android.graphics.Color.HSVToColor(floatArrayOf(it, hsv[1], hsv[2]))) }
                PickerSlider("Saturation", hsv[1], 0f..1f, "${(hsv[1] * 100).roundToInt()}%") { set(android.graphics.Color.HSVToColor(floatArrayOf(hue, it, hsv[2]))) }
                PickerSlider("Brightness", hsv[2], 0f..1f, "${(hsv[2] * 100).roundToInt()}%") { set(android.graphics.Color.HSVToColor(floatArrayOf(hue, hsv[1], it))) }
                val r = (color shr 16) and 0xFF; val g = (color shr 8) and 0xFF; val b = color and 0xFF
                PickerSlider("Red", r.toFloat(), 0f..255f, "$r") { set(android.graphics.Color.rgb(it.roundToInt(), g, b)) }
                PickerSlider("Green", g.toFloat(), 0f..255f, "$g") { set(android.graphics.Color.rgb(r, it.roundToInt(), b)) }
                PickerSlider("Blue", b.toFloat(), 0f..255f, "$b") { set(android.graphics.Color.rgb(r, g, it.roundToInt())) }
                if (recents.isNotEmpty()) {
                    Text("Recent", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in recents) Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(c)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(6.dp)).clickable { set(c); android.graphics.Color.colorToHSV(c, hsv); hue = hsv[0] })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color); onDismiss() }, enabled = Branding.parseColor(hex) != null) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PickerSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.size(width = 84.dp, height = 20.dp))
        Slider(value.coerceIn(range), onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text(shown, style = MaterialTheme.typography.labelMedium, modifier = Modifier.size(width = 40.dp, height = 20.dp))
    }
}
