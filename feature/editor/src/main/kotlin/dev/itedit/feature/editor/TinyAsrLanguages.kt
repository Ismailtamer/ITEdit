package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.whisper.TinyAsrModels

/**
 * TinyASR languages: a dropdown to add or remove each language's model. Languages that share a model file (English,
 * Italian, Spanish, Portuguese) share its download. [onUse] (Auto captions) picks the language for the next run;
 * the model then downloads when captioning starts.
 */
@Composable
internal fun TinyAsrLanguages(onUse: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var pick by rememberSaveable { mutableStateOf("ar") }
    var busy by remember { mutableStateOf<String?>(null) }
    var percent by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val tiny = TinyAsrModels
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("TinyASR languages", style = MaterialTheme.typography.titleSmall)
        val options = tiny.LANGUAGES.map { l ->
            val ready = tick >= 0 && tiny.installed(context, l.model)
            l.code to "${l.name} · ${if (ready) "installed" else "${tiny.sizeMb(l.model)} MB"}"
        }
        ChoiceDropdown("Add or remove a language", options, pick) { pick = it }
        val picked = tiny.LANGUAGES.first { it.code == pick }
        val ready = tick >= 0 && tiny.installed(context, picked.model)
        val shared = tiny.languagesOf(picked.model)
        Text(
            (if (ready) "${picked.name} is on this phone (${tiny.sizeMb(picked.model)} MB)." else "${picked.name}: ${tiny.sizeMb(picked.model)} MB, tap Download to add it (or it downloads when you caption with it).") +
                (if (shared.size > 1) " The same file serves ${shared.joinToString()}." else ""),
            style = MaterialTheme.typography.bodySmall,
        )
        val downloading = busy == picked.model
        if (downloading) {
            Text(if (percent > 0) "Downloading ${picked.name}: $percent%" else "Downloading ${picked.name}…", style = MaterialTheme.typography.bodyMedium)
        } else if (ready) {
            OutlinedButton(onClick = { tiny.delete(context, picked.model); tick++ }, modifier = Modifier.fillMaxWidth()) {
                Text("Remove ${picked.name}" + if (shared.size > 1) " (and the languages sharing its file)" else "")
            }
        } else {
            Button(
                enabled = busy == null,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = picked.model; percent = 0; error = null
                    scope.launch {
                        try {
                            tiny.ensure(context, picked.model) { percent = it.coerceAtLeast(0) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Download failed"
                        } finally {
                            busy = null; tick++
                        }
                    }
                },
            ) { Text("Download ${picked.name} (${tiny.sizeMb(picked.model)} MB)") }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (onUse != null && !downloading) {
            TextButton(onClick = { onUse(picked.code) }) { Text("Caption in ${picked.name}") }
        }
        val onPhone = tiny.LANGUAGES.filter { tick >= 0 && tiny.installed(context, it.model) }
        Text(
            if (onPhone.isEmpty()) "On this phone: no TinyASR language yet." else "On this phone: ${onPhone.joinToString { it.name }}.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
