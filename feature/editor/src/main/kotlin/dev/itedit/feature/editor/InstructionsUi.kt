package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.ai.InstructionPreset
import dev.itedit.core.ai.Instructions
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * "Your instructions": named presets (notes + glossary) the AI follows for translation, caption fixes and auto
 * captions. One is active; edit, add, paste/import or copy them all for safekeeping.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun InstructionsCard(store: AiSettingsStore) {
    val saved by store.instructions.collectAsStateWithLifecycle(initialValue = AiSettingsStore.SavedInstructions(emptyList(), null))
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var editing by remember { mutableStateOf<InstructionPreset?>(null) }
    var importing by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Your instructions", style = MaterialTheme.typography.titleSmall)
            Text(
                "Saved notes and a glossary of names and terms. The active set is used by translation, caption fixes and " +
                    "auto captions (Whisper gets the glossary as spelling hints).",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(saved.activeId == null || saved.active == null, { scope.launch { store.setActiveInstructions(null) } }, label = { Text("None") })
                saved.presets.forEach { p ->
                    FilterChip(saved.activeId == p.id, { scope.launch { store.setActiveInstructions(p.id) } }, label = { Text(p.name) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                saved.active?.let { a -> TextButton(onClick = { editing = a }) { Text("Edit") } }
                TextButton(onClick = { editing = InstructionPreset(UUID.randomUUID().toString(), "My instructions") }) { Text("New") }
                TextButton(onClick = { importing = true }) { Text("Paste / import") }
                if (saved.presets.isNotEmpty()) TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("ITEdit instructions", Instructions.encode(saved.presets)))
                }) { Text("Copy all") }
            }
        }
    }
    editing?.let { p ->
        EditInstructionsDialog(
            p, isNew = saved.presets.none { it.id == p.id },
            onSave = { e -> scope.launch { store.saveInstructions(listOf(e), activate = e.id) }; editing = null },
            onDelete = { scope.launch { store.removeInstructions(p.id) }; editing = null },
            onDismiss = { editing = null },
        )
    }
    if (importing) ImportInstructionsDialog(
        onImport = { text ->
            val presets = Instructions.import(text, "Imported") { UUID.randomUUID().toString() }
            if (presets.isNotEmpty()) scope.launch { store.saveInstructions(presets, activate = presets.first().id) }
            importing = false
        },
        onDismiss = { importing = false },
    )
}

@Composable
private fun EditInstructionsDialog(
    preset: InstructionPreset,
    isNew: Boolean,
    onSave: (InstructionPreset) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(preset.name) }
    var text by rememberSaveable { mutableStateOf(preset.text) }
    var glossary by rememberSaveable { mutableStateOf(preset.glossary) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New instructions" else "Edit instructions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    text, { text = it },
                    label = { Text("Instructions (style, dialect, tone, rules)") },
                    placeholder = { Text("e.g. Use Egyptian Arabic. Keep English brand names in English. Short lines.") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                )
                OutlinedTextField(
                    glossary, { glossary = it },
                    label = { Text("Glossary: one per line, \"term = translation\" optional") },
                    placeholder = { Text("ITEdit\nIsmail\nreel = ريل") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 220.dp),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(preset.copy(name = name.trim().ifEmpty { "My instructions" }, text = text, glossary = glossary)) }) { Text("Save and use") }
        },
        dismissButton = {
            if (!isNew) TextButton(onClick = onDelete) { Text("Delete") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ImportInstructionsDialog(onImport: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste instructions") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Paste your instructions or glossary, or text copied with \"Copy all\". Lines like \"term = translation\" become a glossary.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(text, { text = it }, label = { Text("Instructions") }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 300.dp))
            }
        },
        confirmButton = { Button(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One-line reminder in Auto captions of which instructions apply, with chips to switch. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun InstructionsPicker(store: AiSettingsStore) {
    val saved by store.instructions.collectAsStateWithLifecycle(initialValue = AiSettingsStore.SavedInstructions(emptyList(), null))
    val scope = rememberCoroutineScope()
    if (saved.presets.isEmpty()) {
        Text("Tip: save a glossary of names and your rules in AI tools > Your instructions.", style = MaterialTheme.typography.bodySmall)
        return
    }
    Text("Your instructions", style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(saved.active == null, { scope.launch { store.setActiveInstructions(null) } }, label = { Text("None") })
        saved.presets.forEach { p -> FilterChip(saved.activeId == p.id, { scope.launch { store.setActiveInstructions(p.id) } }, label = { Text(p.name) }) }
    }
}
