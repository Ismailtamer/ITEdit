package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
            (if (ready) "${picked.name} is on this phone (${tiny.sizeMb(picked.model)} MB)." else "${picked.name}: ${tiny.sizeMb(picked.model)} MB, downloads when you caption with it.") +
                (if (shared.size > 1) " The same file serves ${shared.joinToString()}." else ""),
            style = MaterialTheme.typography.bodySmall,
        )
        if (ready) {
            TextButton(onClick = { tiny.delete(context, picked.model); tick++ }) {
                Text("Remove ${picked.name}" + if (shared.size > 1) " (and the languages sharing its file)" else "")
            }
        } else if (onUse != null) {
            TextButton(onClick = { onUse(picked.code) }) { Text("Use ${picked.name}: it downloads on Start") }
        }
    }
}
