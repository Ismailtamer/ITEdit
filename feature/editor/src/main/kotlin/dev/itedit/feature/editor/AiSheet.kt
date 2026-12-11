package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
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
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.CaptionAi
import dev.itedit.core.ai.Languages
import kotlinx.coroutines.launch

/** AI tools (P3-02): caption cleanup and translation through the user's own free providers, plus their settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSheet(ai: CaptionAiController, onSilences: () -> Unit, onFillers: () -> Unit, onReframe: () -> Unit, onScript: () -> Unit, onDismiss: () -> Unit) {
    val state by ai.state.collectAsStateWithLifecycle()
    val saved by ai.settings.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    val added by ai.settings.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    val hasAddedEngines = added.any { it.engine.enabled && it.engine.kind == AddedEngine.Kind.TRANSLATION }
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
            InstructionsCard(ai.settings)
            val working = state as? CaptionAiController.State.Working
            if (working != null) {
                ProgressLine(
                    if (working.total > 1) "Working on part ${working.done + 1} of ${working.total}" else "Working…",
                    if (working.total > 1) percentOf(working.done, working.total) else null,
                )
                OutlinedButton(onClick = ai::dismiss) { Text("Cancel") }
            } else {
                Button(onClick = { ai.run(CaptionAi.Task.CLEANUP, "") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Fix caption spelling and punctuation")
                }
                TranslateCard(ai, saved, hasAddedEngines, language) { language = it }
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
            HorizontalDivider()
            AddedEnginesSection(ai)
        }
    }
}

/**
 * Engines from a GitHub link (P3-01f): paste a repo link, pick what it offers, remove it later. Speech engines show
 * up in Auto captions; translation engines are tried first by "Translate captions".
 */
@Composable
private fun AddedEnginesSection(ai: CaptionAiController) {
    val search by ai.engineSearch.collectAsStateWithLifecycle()
    val engines by ai.settings.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    var link by rememberSaveable { mutableStateOf("") }
    Text("Added engines", style = MaterialTheme.typography.titleMedium)
    Text(
        "Paste a GitHub link to a speech or translation engine. It works when the repo has an itedit-engine.json " +
            "file (an online API or a Whisper model for this phone) or Whisper models (ggml-*.bin) in its latest release.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(link, { link = it }, label = { Text("GitHub link") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { ai.findEngines(link) }, enabled = link.isNotBlank() && search != CaptionAiController.EngineSearch.Busy) {
            Text("Find")
        }
    }
    when (val s = search) {
        CaptionAiController.EngineSearch.Busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is CaptionAiController.EngineSearch.Failed ->
            Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        is CaptionAiController.EngineSearch.Found -> s.engines.forEach { e ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = MaterialTheme.typography.titleSmall)
                        Text(engineSummary(e), style = MaterialTheme.typography.bodySmall)
                    }
                    val already = engines.any { it.engine.id == e.id }
                    Button(onClick = { ai.addEngine(e) }) { Text(if (already) "Update" else "Add") }
                }
            }
        }
        CaptionAiController.EngineSearch.Idle -> Unit
    }
    engines.forEach { AddedEngineCard(ai, it) }
}

private fun engineSummary(e: AddedEngine): String {
    val what = if (e.kind == AddedEngine.Kind.SPEECH) "Captions" else "Translation"
    val where = if (e.onPhone) "on this phone, ${e.approxMb} MB download" else "online, ${e.model} at ${e.baseUrl}"
    return "$what · $where"
}

@Composable
private fun AddedEngineCard(ai: CaptionAiController, saved: AiSettingsStore.SavedEngine) {
    val e = saved.engine
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var key by remember(saved) { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.titleSmall)
                    Text(engineSummary(e), style = MaterialTheme.typography.bodySmall)
                    Text(e.source, style = MaterialTheme.typography.bodySmall, textDecoration = TextDecoration.Underline,
                        modifier = Modifier.clickable { uri.openUri(e.source) })
                }
                Switch(e.enabled, { on -> scope.launch { ai.saveEngine(e.copy(enabled = on), null) } })
            }
            if (e.needsKey) {
                OutlinedTextField(
                    key, { key = it },
                    label = { Text(if (saved.hasKey) "Key saved (type to replace)" else "API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (key.isNotEmpty()) Button(onClick = { scope.launch { ai.saveEngine(e, key) } }) { Text("Save key") }
                e.keyPage?.let { page -> TextButton(onClick = { uri.openUri(page) }) { Text("Get a key") } }
                DeleteButton("Remove") { confirmRemove = true }
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${e.name}?") },
            text = { Text(if (e.onPhone) "Its downloaded model and settings are deleted from this phone." else "Its settings and key are deleted from this phone.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; ai.removeEngine(e) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Translation into one language, line by line, so videos that switch languages (e.g. Arabic and English) come out
 * fully translated. Source and target come from a searchable list with Arabic dialects. The engine is one provider,
 * all of them in order, or "Best for Arabic" (the default when either side is Arabic).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TranslateCard(ai: CaptionAiController, saved: List<AiSettingsStore.Saved>, hasAdded: Boolean, language: String, onLanguage: (String) -> Unit) {
    var from by rememberSaveable { mutableStateOf("") }
    // "" = default (Best for Arabic when Arabic is involved, else Auto), "auto", "arabic", "google" or a provider name.
    var pick by rememberSaveable { mutableStateOf("") }
    var newTrack by rememberSaveable { mutableStateOf(true) }
    val engines = saved.filter { it.config.enabled && it.config.provider.chat && (!it.config.provider.needsKey || it.hasKey) }.map { it.config.provider } +
        if (hasAdded) listOf(AiProvider.ADDED) else emptyList()
    val arabic = Languages.isArabic(language) || Languages.isArabic(from)
    val choice = pick.ifEmpty { if (arabic) "arabic" else "auto" }.let { c ->
        if (c in setOf("auto", "arabic", "google") || engines.any { it.name == c }) c else "auto"
    }
    val only = engines.firstOrNull { it.name == choice }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Translate captions", style = MaterialTheme.typography.titleSmall)
            Text("Works when the video mixes languages: each line is translated from whatever language it is in.", style = MaterialTheme.typography.bodySmall)
            if (ai.hasSelection) {
                Text("Only your selection: the selected captions, or the captions under the selected clips.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            LanguageField("From", from, auto = "Detect each line", onPick = { from = it })
            LanguageField("Into", language, auto = null, onPick = onLanguage)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Languages.COMMON.forEach { l -> FilterChip(Languages.find(language) == l, { onLanguage(l.name) }, label = { Text(l.name) }) }
            }
            Text("Engine", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(choice == "arabic", { pick = "arabic" }, label = { Text("Best for Arabic (recommended)") })
                FilterChip(choice == "auto", { pick = "auto" }, label = { Text("Auto (in order)") })
                FilterChip(choice == "google", { pick = "google" }, label = { Text("Google · on this phone, no key") })
                engines.forEach { p -> FilterChip(choice == p.name, { pick = p.name }, label = { Text(if (p == AiProvider.ADDED) "Added engines" else p.label.substringBefore(" (")) }) }
            }
            when {
                choice == "arabic" -> Text(
                    "Uses the strongest Arabic engine you turned on: Gemini, then Claude, OpenAI, Grok, Qwen, DeepSeek, Jais on Ollama. " +
                        "Dialects are kept as spoken (e.g. Egyptian stays Egyptian).",
                    style = MaterialTheme.typography.bodySmall,
                )
                choice == "google" -> Text(
                    "Each language downloads once from Google (about 30 MB). Arabic dialects come out as Modern Standard Arabic.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val costly = if (choice == "arabic" || choice == "auto") engines.mapNotNull { it.cost } else listOfNotNull(only?.cost)
            costly.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep the original captions (new track)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(newTrack, { newTrack = it })
            }
            Button(
                onClick = {
                    when (choice) {
                        "google" -> ai.translateOnDevice(language, newTrack)
                        "arabic" -> ai.run(CaptionAi.Task.TRANSLATE, language, newTrack, from = from, order = AiRouter.BEST_FOR_ARABIC)
                        else -> ai.run(CaptionAi.Task.TRANSLATE, language, newTrack, only, from)
                    }
                },
                enabled = language.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (ai.hasSelection) "Translate selected captions" else "Translate captions")
            }
        }
    }
}

/** Shows the chosen language; tapping opens a searchable list. [auto] names the "no language" choice, if allowed. */
@Composable
private fun LanguageField(label: String, value: String, auto: String?, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = value.ifBlank { auto.orEmpty() }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text("$label: $shown", Modifier.weight(1f))
        Languages.find(value)?.native?.takeIf { it != shown }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (open) LanguagePicker(label, auto, onDismiss = { open = false }) { onPick(it); open = false }
}

@Composable
private fun LanguagePicker(title: String, auto: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val hits = remember(query) { Languages.search(query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text("Search ${Languages.ALL.size} languages and dialects") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (auto != null && query.isBlank()) item { LanguageRow(auto, "") { onPick("") } }
                    if (query.isNotBlank() && Languages.find(query) == null) item { LanguageRow("Use \"${query.trim()}\"", "Typed by hand") { onPick(query.trim()) } }
                    items(hits, key = { it.code }) { l -> LanguageRow(l.name, l.native) { onPick(l.name) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun LanguageRow(name: String, native: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (native.isNotEmpty() && native != name) Text(native, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
                    p.keyPage?.let { page -> TextButton(onClick = { uri.openUri(page) }) { Text(if (p.cost == null) "Get a free key" else "Get a key") } }
                    if (saved.hasKey) TextButton(onClick = { save(true) }) { Text("Remove key") }
                }
            }
            if (p != AiProvider.CLIPBOARD) {
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (p.models.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    p.models.forEach { (label, id) -> FilterChip(model == id, { model = id }, label = { Text(label) }) }
                }
                if (p == AiProvider.OLLAMA) Text(
                    "For Arabic, pick a Jais model, then run \"ollama pull\" with that name on your computer once.",
                    style = MaterialTheme.typography.bodySmall,
                )
                p.cost?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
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
