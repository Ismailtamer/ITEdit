package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.Gradio
import dev.itedit.core.ai.MyVoice
import dev.itedit.core.ai.MyVoiceBook
import dev.itedit.core.ai.VoiceEngine
import dev.itedit.core.ai.VoiceEngines

/**
 * The My voices part of the TTS sheet: engine plugins (each linked to its original project and checked for updates),
 * saved voices, the designed-voice controls, the server address and the add-a-voice form.
 */
@Composable
internal fun MyVoicesPanel(
    book: MyVoiceBook, selected: MyVoice?, adding: Boolean, addingEngine: Boolean, caption: String, onCaption: (String) -> Unit,
    onSelect: (MyVoice) -> Unit, onAdd: () -> Unit, onDelete: (MyVoice) -> Unit, onServer: (String) -> Unit, onEngine: (String) -> Unit,
    onAddEngine: () -> Unit, onRemoveEngine: (String) -> Unit, engineLink: String, onEngineLink: (String) -> Unit,
    upstream: Map<String, String>, onCheck: (VoiceEngine) -> Unit,
    design: Boolean, onDesign: (Boolean) -> Unit, gender: String, onGender: (String) -> Unit, age: String, onAge: (String) -> Unit,
    pitch: String, onPitch: (String) -> Unit, designDialect: String, onDesignDialect: (String) -> Unit,
    newName: String, onName: (String) -> Unit, newRef: String, onRef: (String) -> Unit,
    newDialect: String, onDialect: (String) -> Unit, consent: Boolean, onConsent: (Boolean) -> Unit,
    hasSample: Boolean, onPick: () -> Unit,
) {
    val engine = book.active
    val canDesign = engine.designApi != null
    val uri = LocalUriHandler.current
    var server by remember(book.activeServer) { mutableStateOf(book.activeServer) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (addingEngine) {
            Text("Add a voice engine from its GitHub repo. The repo needs an itedit-voice.json file that describes the Gradio server to call; ITEdit never runs the repo's code.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(engineLink, onEngineLink, Modifier.fillMaxWidth(), singleLine = true, label = { Text("GitHub repo link") })
            return@Column
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            book.engines.forEach { e -> FilterChip(selected = e.id == engine.id, onClick = { onEngine(e.id) }, label = { Text(e.name) }) }
            OutlinedButton(onClick = onAddEngine) { Text("+ Engine") }
        }
        Text(engine.note, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { uri.openUri(engine.repo) }) { Text("Original project") }
            TextButton(onClick = { onCheck(engine) }) { Text("Check for updates") }
            if (book.custom.any { it.id == engine.id }) TextButton(onClick = { onRemoveEngine(engine.id) }) { Text("Remove engine") }
        }
        upstream[engine.id]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (engine.license.isNotBlank()) Text("Licence: ${engine.license}", style = MaterialTheme.typography.labelSmall)
        if (engine.noSample) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                engine.styles.forEach { st -> FilterChip(selected = st.caption == caption, onClick = { onCaption(st.caption) }, label = { Text(st.label) }) }
            }
            OutlinedTextField(
                caption, onCaption, Modifier.fillMaxWidth().heightIn(min = 72.dp),
                label = { Text("Voice description (Arabic). Edit it to change the voice") },
            )
            Text("Leave the text box empty and tap Listen to hear a short test sentence.", style = MaterialTheme.typography.bodySmall)
        } else if (canDesign && !adding) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = design, onCheckedChange = onDesign)
                Text("Design a voice instead of copying a sample", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (canDesign && design && !adding) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceEngines.GENDERS.forEach { g -> FilterChip(selected = g == gender, onClick = { onGender(g) }, label = { Text(g.substringBefore(" /")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceEngines.AGES.forEach { a -> FilterChip(selected = a == age, onClick = { onAge(a) }, label = { Text(a.substringBefore(" /")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceEngines.PITCHES.forEach { pt -> FilterChip(selected = pt == pitch, onClick = { onPitch(pt) }, label = { Text(pt.substringBefore(" Pitch")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Gradio.DIALECTS.forEach { d -> FilterChip(selected = d == designDialect, onClick = { onDesignDialect(d) }, label = { Text(d.substringBefore(" (")) }) }
            }
            Text("No sample needed. Each piece of long text may sound a little different. Arabic with diacritics works best.", style = MaterialTheme.typography.bodySmall)
        } else if (engine.noSample) {
            // no sample, nothing to add
        } else if (adding) {
            OutlinedTextField(newName, onName, Modifier.fillMaxWidth(), label = { Text("Voice name") }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Gradio.DIALECTS.forEach { d -> FilterChip(selected = d == newDialect, onClick = { onDialect(d) }, label = { Text(d.substringBefore(" (")) }) }
            }
            OutlinedButton(onClick = onPick) { Text(if (hasSample) "Sample picked (tap to change)" else "Pick a 10–30 s audio sample") }
            OutlinedTextField(
                newRef, onRef, Modifier.fillMaxWidth().heightIn(min = 72.dp),
                label = { Text(if (engine.refTextRequired) "Exactly what the sample says" else "What the sample says (optional here, ${VoiceEngines.BUILT_IN.first { it.refTextRequired }.name} needs it)") },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = consent, onCheckedChange = onConsent)
                Text("This is my own voice, or the speaker agreed to a synthetic copy.", style = MaterialTheme.typography.bodySmall)
            }
            Text("The sample and your text are sent to the server below to make the audio.", style = MaterialTheme.typography.bodySmall)
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                book.voices.forEach { v -> FilterChip(selected = v.id == selected?.id, onClick = { onSelect(v) }, label = { Text(v.name) }) }
                OutlinedButton(onClick = onAdd) { Text("+ New voice") }
            }
            if (book.voices.isEmpty()) Text("No voices yet. Add a clean sample of your own voice (or someone who agreed) and it stays here for any text.", style = MaterialTheme.typography.bodySmall)
            selected?.let { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v.dialect.substringBefore(" ("), style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { onDelete(v) }) { Text("Delete voice") }
                }
            }
        }
        OutlinedTextField(
            server, { server = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("${engine.name} server (public Space, or your own PC or Colab)") },
            trailingIcon = { TextButton(onClick = { onServer(Gradio.normalizeServer(server)) }, enabled = server.isNotBlank() && server != book.activeServer) { Text("Save") } },
        )
        Text("Free, but the shared Space can queue for minutes. Results vary with the sample.", style = MaterialTheme.typography.bodySmall)
    }
}
