package dev.itedit.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import dev.itedit.core.project.NumberInput

/**
 * A slider's value label that can be tapped to type an exact number (N-31). [shown] is what the label shows;
 * the typed number is in the same units and goes through [onSet] (the caller converts and clamps).
 */
@Composable
internal fun TypeInValue(shown: String, modifier: Modifier = Modifier, onSet: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Text(
        shown,
        modifier.clickable { open = true },
        style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
    )
    if (open) {
        var text by remember { mutableStateOf(shown.filter { it.isDigit() || it == '.' || it == '-' || it == ',' }) }
        val parsed = NumberInput.parse(text)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Exact value") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = parsed == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = { TextButton(enabled = parsed != null, onClick = { parsed?.let(onSet); open = false }) { Text("Set") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}
