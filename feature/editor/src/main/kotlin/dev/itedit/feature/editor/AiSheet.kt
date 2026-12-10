package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.CaptionAi
import kotlinx.coroutines.launch

/** AI tools (P3-02): caption cleanup and translation through the user's own free providers, plus their settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSheet(ai: CaptionAiController, onSilences: () -> Unit, onFillers: () -> Unit, onReframe: () -> Unit, onScript: () -> Unit, onDismiss: () -> Unit) {
    val state by ai.state.collectAsStateWithLifecycle()
    val saved by ai.settings.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    var language by rememberSaveable { mutableStateOf("English") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("AI tools", style = MaterialTheme.typography.titleLarge)
            Text(
                "Your captions are sent only to the providers you turn on below. You review every change before it is applied.",
                style = MaterialTheme.typography.bodySmall,
            )
            val working = state as? CaptionAiController.State.Working
            if (working != null) {
                Text("Working on part ${working.done + 1} of ${working.total}…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = ai::dismiss) { Text("Cancel") }
            } else {
                Button(onClick = { ai.run(CaptionAi.Task.CLEANUP, "") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Fix caption spelling and punctuation")
                }
                TranslateCard(ai, saved, language) { language = it }
                OutlinedButton(onClick = ai::suggestTitles, modifier = Modifier.fillMaxWidth()) { Text("Suggest titles from captions") }
            }
            OutlinedButton(onClick = onScript, modifier = Modifier.fillMaxWidth()) { Text("Script to rough cut") }
            OutlinedButton(onClick = onSilences, modifier = Modifier.fillMaxWidth()) { Text("Remove silences (on this phone)") }
            OutlinedButton(onClick = onFillers, modifier = Modifier.fillMaxWidth()) { Text("Cut filler words: um, uh (on this phone)") }
            OutlinedButton(onClick = onReframe, modifier = Modifier.fillMaxWidth()) { Text("Auto-reframe, e.g. 16:9 to 9:16 (on this phone)") }
            HorizontalDivider()
            Text("Providers (tried in this order)", style = MaterialTheme.typography.titleMedium)
            saved.forEach { ProviderCard(ai, it) }
            OutlinedButton(onClick = ai::test, modifier = Modifier.fillMaxWidth()) { Text("Test connection") }
        }
    }
}

/**
 * Translation into one language, line by line, so videos that switch languages (e.g. Arabic and English) come out
 * fully translated. The engine is any provider the user turned on, or all of them in order.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TranslateCard(ai: CaptionAiController, saved: List<AiSettingsStore.Saved>, language: String, onLanguage: (String) -> Unit) {
    var engine by rememberSaveable { mutableStateOf<AiProvider?>(null) }
    var newTrack by rememberSaveable { mutableStateOf(true) }
    val engines = saved.filter { it.config.enabled && it.config.provider.chat && (!it.config.provider.needsKey || it.hasKey) }.map { it.config.provider }
    if (engine != null && engine !in engines) engine = null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Translate captions", style = MaterialTheme.typography.titleSmall)
            Text("Works when the video mixes languages: each line is translated from whatever language it is in.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(language, onLanguage, label = { Text("Into") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("English", "Arabic", "French", "Spanish").forEach { l ->
                    FilterChip(language == l, { onLanguage(l) }, label = { Text(l) })
                }
            }
            Text("Engine", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(engine == null, { engine = null }, label = { Text("Auto (in order)") })
                engines.forEach { p -> FilterChip(engine == p, { engine = p }, label = { Text(p.label.substringBefore(" (")) }) }
            }
            if (engine == AiProvider.OPENAI) Text("OpenAI bills your own account for each use.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep the original captions (new track)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(newTrack, { newTrack = it })
            }
            Button(onClick = { ai.run(CaptionAi.Task.TRANSLATE, language, newTrack, engine) }, enabled = language.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Translate captions")
            }
        }
    }
}

@Composable
private fun ProviderCard(ai: CaptionAiController, saved: AiSettingsStore.Saved) {
    val p = saved.config.provider
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    // Re-seeded when the stored settings change.
    var enabled by remember(saved) { mutableStateOf(saved.config.enabled) }
    var model by remember(saved) { mutableStateOf(saved.config.model) }
    var url by remember(saved) { mutableStateOf(saved.config.baseUrl) }
    var key by remember(saved) { mutableStateOf("") }
    val dirty = enabled != saved.config.enabled || model != saved.config.model || url != saved.config.baseUrl || key.isNotEmpty()
    val save = { removeKey: Boolean ->
        scope.launch {
            ai.save(saved.config.copy(enabled = enabled, model = model, baseUrl = url), if (removeKey) "" else key.ifEmpty { null })
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(enabled, { enabled = it })
            }
            if (p.needsKey) {
                OutlinedTextField(
                    key, { key = it },
                    label = { Text(if (saved.hasKey) "Key saved (type to replace)" else "API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    p.keyPage?.let { page -> TextButton(onClick = { uri.openUri(page) }) { Text("Get a free key") } }
                    if (saved.hasKey) TextButton(onClick = { save(true) }) { Text("Remove key") }
                }
            }
            if (p != AiProvider.CLIPBOARD) {
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                Text("Copies a prompt for the Claude app; you paste its reply back here.", style = MaterialTheme.typography.bodySmall)
            }
            if (p == AiProvider.OLLAMA) {
                OutlinedTextField(url, { url = it }, label = { Text("Computer address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            saved.config.copy(model = model, baseUrl = url).problem()?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (dirty) Button(onClick = { save(false) }) { Text("Save") }
        }
    }
}

/** Paste box for the Claude app reply and the diff review. Shown over the editor whenever the AI needs the user. */
@Composable
internal fun CaptionAiDialogs(ai: CaptionAiController, onAddTitle: (String) -> Unit) {
    val state by ai.state.collectAsStateWithLifecycle()
    when (val s = state) {
        is CaptionAiController.State.Paste -> PasteDialog(ai, s.prompt)
        is CaptionAiController.State.TitlePaste -> PasteDialog(ai, s.prompt)
        is CaptionAiController.State.ScriptPaste -> PasteDialog(ai, s.prompt)
        is CaptionAiController.State.TitleIdeas -> TitleIdeasDialog(ai, s, onAddTitle)
        is CaptionAiController.State.Review -> ReviewDialog(ai, s)
        else -> Unit
    }
}

@Composable
private fun PasteDialog(ai: CaptionAiController, prompt: String) {
    val context = LocalContext.current
    var reply by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = ai::dismiss,
        title = { Text("Use the Claude app") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Copy the prompt and paste it into a Claude chat.\n2. Copy Claude's whole reply and paste it below.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { copy(context, prompt) }) { Text("Copy prompt") }
                    OutlinedButton(onClick = { openClaude(context) }) { Text("Open Claude") }
                }
                OutlinedTextField(reply, { reply = it }, label = { Text("Claude's reply") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp))
            }
        },
        confirmButton = { Button(onClick = { ai.paste(reply) }, enabled = reply.isNotBlank()) { Text("Check reply") } },
        dismissButton = { TextButton(onClick = ai::dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ReviewDialog(ai: CaptionAiController, s: CaptionAiController.State.Review) {
    val picked = remember(s) { mutableStateListOf<Int>().apply { addAll(s.parsed.changes.map { it.index }) } }
    AlertDialog(
        onDismissRequest = ai::dismiss,
        title = { Text("Review ${s.parsed.changes.size} changes") },
        text = {
            Column {
                Text("From ${s.via}. Untick any line to keep it as it is.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(s.parsed.changes, key = { it.index }) { c ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
                            Checkbox(c.index in picked, { on -> if (on) picked += c.index else picked -= c.index })
                            Column {
                                Text(
                                    "${c.index + 1}. ${c.before}",
                                    style = MaterialTheme.typography.bodySmall,
                                    textDecoration = TextDecoration.LineThrough,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(c.after, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { ai.apply(picked.toSet()) }, enabled = picked.isNotEmpty()) {
                Text(if (s.newTrack) "Add as new track" else "Apply ${picked.size}")
            }
        },
        dismissButton = { TextButton(onClick = ai::dismiss) { Text("Discard") } },
    )
}

/** Each idea has its own Add; added titles are normal title layers at the playhead, editable like any other. */
@Composable
private fun TitleIdeasDialog(ai: CaptionAiController, s: CaptionAiController.State.TitleIdeas, onAdd: (String) -> Unit) {
    val added = remember(s) { mutableStateListOf<String>() }
    AlertDialog(
        onDismissRequest = ai::dismiss,
        title = { Text("Title ideas") },
        text = {
            Column {
                Text("From ${s.via}. Add any you like at the playhead; tap a title later to edit it.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(s.ideas) { idea ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            Text(idea, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { onAdd(idea); added += idea }, enabled = idea !in added) {
                                Text(if (idea in added) "Added" else "Add")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ai::dismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = ai::suggestTitles) { Text("More ideas") } },
    )
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("ITEdit prompt", text))
}

private fun openClaude(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage("com.anthropic.claude") ?: return
    context.startActivity(intent)
}
