package dev.itedit.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.EngineSetup
import kotlinx.coroutines.launch

/** Dropdown picks that are not a provider. Provider picks use the enum name; added engines use [ADDED] + id. */
private const val GITHUB = "github"
private const val PHONE = "phone"
private const val TINYASR = "tinyasr"
private const val ADDED = "added:"

/**
 * Engines tab (P3-02b): one dropdown lists every engine (free, your computer, paid, added from GitHub, on this
 * phone) with its status. Picking one shows only the fields it needs, checks them as you type, and offers a
 * per-engine test. Below, the engines in use, in the order they are tried, each with a quick on/off switch.
 */
@Composable
internal fun EnginesTab(ai: CaptionAiController, saved: List<AiSettingsStore.Saved>, added: List<AiSettingsStore.SavedEngine>) {
    var pick by rememberSaveable { mutableStateOf<String?>(null) }
    Text(
        "All engines live here, once, for every AI function. Pick one to set it up; an engine used by more than one " +
            "function is marked \"Used for both\" and its key is shared. Only engines you turn on are used.",
        style = MaterialTheme.typography.bodySmall,
    )
    EnginePicker(pick, saved, added) { pick = it }
    val savedPick = saved.firstOrNull { it.config.provider.name == pick }
    val addedPick = added.firstOrNull { ADDED + it.engine.id == pick }
    when {
        savedPick != null -> EngineForm(ai, savedPick)
        addedPick != null -> AddedEngineCard(ai, addedPick) { pick = null }
        pick == GITHUB -> GitHubFinder(ai)
        pick == TINYASR -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Small speech model that runs on this phone, offline (Apache-2.0, 75 languages, about 30-38 MB each). " +
                    "Choose it in Auto captions and pick the spoken language there; it can't detect the language or translate.",
                style = MaterialTheme.typography.bodyMedium,
            )
            TinyAsrLanguages()
        }
        pick == PHONE -> Text(
            "Nothing to set up: Whisper captions and Google translation run on this phone, offline after a one-time " +
                "model download. Choose them in Auto captions and Translate captions.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val inUse = saved.filter { it.config.enabled || it.hasKey }
    if (inUse.isNotEmpty() || added.isNotEmpty()) {
        HorizontalDivider()
        SectionTitle("Your engines (tried in this order)")
        inUse.forEach { s ->
            val scope = rememberCoroutineScope()
            EngineRow(EngineSetup.short(s.config.provider), status(s), s.config.enabled, onOpen = { pick = s.config.provider.name }) { on ->
                scope.launch { ai.save(s.config.copy(enabled = on), null) }
            }
        }
        added.forEach { s ->
            val scope = rememberCoroutineScope()
            EngineRow(s.engine.name, engineSummary(s.engine), s.engine.enabled, onOpen = { pick = ADDED + s.engine.id }) { on ->
                scope.launch { ai.saveEngine(s.engine.copy(enabled = on), null) }
            }
        }
    }
}

private fun status(s: AiSettingsStore.Saved): String = when {
    s.ready -> "On"
    s.config.enabled -> "Needs a key"
    else -> "Off"
}

@Composable
private fun EngineRow(name: String, detail: String, on: Boolean, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onToggle)
    }
}

@Composable
private fun EnginePicker(pick: String?, saved: List<AiSettingsStore.Saved>, added: List<AiSettingsStore.SavedEngine>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = when {
        pick == null -> "Choose an engine"
        pick == GITHUB -> "Add from a GitHub link"
        pick == PHONE -> "On this phone (Whisper, Google)"
        pick == TINYASR -> "TinyASR captions"
        pick.startsWith(ADDED) -> added.firstOrNull { ADDED + it.engine.id == pick }?.engine?.name ?: "Added engine"
        else -> runCatching { EngineSetup.short(AiProvider.valueOf(pick)) }.getOrDefault(pick)
    }
    DropdownField("Engine", shown) { close ->
        val choose = { id: String -> onPick(id); close() }
        MenuHeader("On this phone")
        MenuItem("Whisper captions, Google translation", "No setup") { choose(PHONE) }
        MenuItem("TinyASR captions (Arabic, English, ...)", "Downloads per language") { choose(TINYASR) }
        EngineSetup.byGroup().forEach { (group, providers) ->
            MenuHeader(group.title)
            providers.forEach { p ->
                val s = saved.firstOrNull { it.config.provider == p }
                MenuItem(EngineSetup.short(p), s?.let(::status) ?: "Off") { choose(p.name) }
            }
        }
        MenuHeader("From GitHub")
        added.forEach { s -> MenuItem(s.engine.name, if (s.engine.enabled) "On" else "Off") { choose(ADDED + s.engine.id) } }
        MenuItem("Add from a GitHub link…", "") { choose(GITHUB) }
    }
}

@Composable
private fun MenuHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun MenuItem(label: String, status: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = { if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = onClick,
    )
}

/** A real dropdown field (label, current value, arrow); [content] fills the menu and calls `close` after a pick. */
@Composable
internal fun DropdownField(label: String, shown: String, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            shown, {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { Text("▾", Modifier.padding(end = 8.dp)) },
            modifier = Modifier.fillMaxWidth(),
        )
        // The field is read-only; a transparent layer on top makes the whole thing one tap target.
        Box(Modifier.matchParentSize().clickable { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.fillMaxWidth(0.92f)) { content { open = false } }
    }
}

/** A plain single-choice dropdown: [options] are id to label. */
@Composable
internal fun ChoiceDropdown(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    DropdownField(label, options.firstOrNull { it.first == selected }?.second.orEmpty()) { close ->
        options.forEach { (id, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(id); close() }) }
    }
}

/** Only the fields this provider needs, checked as you type; Test runs one request with what is typed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EngineForm(ai: CaptionAiController, saved: AiSettingsStore.Saved) {
    val p = saved.config.provider
    val fields = EngineSetup.fields(p)
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    // Re-seeded when the stored settings change.
    var model by remember(saved) { mutableStateOf(saved.config.model) }
    var url by remember(saved) { mutableStateOf(saved.config.baseUrl) }
    var key by remember(saved) { mutableStateOf("") }
    var test by remember(saved) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val draft = saved.config.copy(model = model.trim(), baseUrl = url.trim())
    val problems = EngineSetup.problems(draft, key, saved.hasKey)
    val dirty = model != saved.config.model || url != saved.config.baseUrl || key.isNotEmpty()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.label, style = MaterialTheme.typography.titleSmall)
            p.cost?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Text(EngineSetup.usedBy(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (p == AiProvider.CLIPBOARD) {
                Text("Nothing to fill in: it copies a prompt for the Claude app and you paste its reply back.", style = MaterialTheme.typography.bodySmall)
            }
            if (EngineSetup.Field.KEY in fields) {
                OutlinedTextField(
                    key, { key = it; test = null },
                    label = { Text(if (saved.hasKey) "Key saved (type to replace)" else "API key") },
                    singleLine = true,
                    isError = key.isNotEmpty() && EngineSetup.keyProblem(p, key, saved.hasKey) != null,
                    supportingText = (EngineSetup.keyProblem(p, key, saved.hasKey).takeIf { key.isNotEmpty() } ?: EngineSetup.keyHint(p, key))?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    p.keyPage?.let { page -> TextButton(onClick = { uri.openUri(page) }) { Text(if (p.cost == null) "Get a free key" else "Get a key") } }
                    if (saved.hasKey) TextButton(onClick = { scope.launch { ai.save(saved.config, "") } }) { Text("Remove key") }
                }
            }
            if (EngineSetup.Field.ADDRESS in fields) {
                OutlinedTextField(
                    url, { url = it; test = null },
                    label = { Text("Computer address") },
                    placeholder = { Text(p.defaultUrl) },
                    singleLine = true,
                    isError = draft.problem() != null && url != saved.config.baseUrl,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (EngineSetup.Field.MODEL in fields) {
                OutlinedTextField(model, { model = it; test = null }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (p.models.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    p.models.forEach { (label, id) -> FilterChip(model == id, { model = id; test = null }, label = { Text(label) }) }
                }
                if (p == AiProvider.OLLAMA) Text(
                    "For Arabic, pick a Jais model, then run \"ollama pull\" with that name on your computer once.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // The key problem is shown under its field; list the rest here.
            problems.filter { it != EngineSetup.keyProblem(p, key, saved.hasKey) || key.isEmpty() }.forEach {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (testing) ProgressLine("Testing…", null)
            test?.let { (ok, msg) ->
                Text(
                    (if (ok) "✓ " else "✗ ") + msg,
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (dirty || !saved.config.enabled) {
                    Button(
                        onClick = { scope.launch { ai.save(draft.copy(enabled = true), key.trim().ifEmpty { null }) } },
                        enabled = problems.isEmpty(),
                    ) { Text("Save and use") }
                } else {
                    TextButton(onClick = { scope.launch { ai.save(saved.config.copy(enabled = false), null) } }) { Text("Stop using") }
                }
                if (p.chat && p != AiProvider.CLIPBOARD) OutlinedButton(
                    onClick = {
                        testing = true
                        scope.launch { test = ai.testOne(draft, key); testing = false }
                    },
                    enabled = problems.isEmpty() && !testing,
                ) { Text("Test") }
            }
        }
    }
}

/**
 * Engines from a GitHub link (P3-01f): paste a repo link, pick what it offers. Speech engines show up in Auto
 * captions; translation engines are tried first by "Translate captions".
 */
@Composable
private fun GitHubFinder(ai: CaptionAiController) {
    val search by ai.engineSearch.collectAsStateWithLifecycle()
    val engines by ai.settings.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    var link by rememberSaveable { mutableStateOf("") }
    Text(
        "Paste a GitHub link to a speech or translation engine. It works when the repo has an itedit-engine.json " +
            "file (an online API or a Whisper model for this phone) or Whisper models (ggml-*.bin) in its latest release.",
        style = MaterialTheme.typography.bodySmall,
    )
    val linkOk = link.isBlank() || link.contains("github.com/")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            link, { link = it },
            label = { Text("GitHub link") },
            placeholder = { Text("https://github.com/owner/repo") },
            isError = !linkOk,
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { ai.findEngines(link) }, enabled = link.isNotBlank() && linkOk && search != CaptionAiController.EngineSearch.Busy) {
            Text("Find")
        }
    }
    if (!linkOk) Text("Use a github.com link", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    when (val s = search) {
        CaptionAiController.EngineSearch.Busy -> ProgressLine("Searching…", null)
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
}

private fun engineSummary(e: AddedEngine): String {
    val what = if (e.kind == AddedEngine.Kind.SPEECH) "Captions" else "Translation"
    val where = if (e.onPhone) "on this phone, ${e.approxMb} MB download" else "online, ${e.model} at ${e.baseUrl}"
    return "$what · $where"
}

@Composable
private fun AddedEngineCard(ai: CaptionAiController, saved: AiSettingsStore.SavedEngine, onRemoved: () -> Unit) {
    val e = saved.engine
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var key by remember(saved) { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(e.name, style = MaterialTheme.typography.titleSmall)
            Text(engineSummary(e), style = MaterialTheme.typography.bodySmall)
            Text(e.source, style = MaterialTheme.typography.bodySmall, textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uri.openUri(e.source) })
            if (e.needsKey) {
                OutlinedTextField(
                    key, { key = it },
                    label = { Text(if (saved.hasKey) "Key saved (type to replace)" else "API key") },
                    singleLine = true,
                    isError = key.isNotEmpty() && key.trim().any { it.isWhitespace() },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (key.isNotBlank()) Button(onClick = { scope.launch { ai.saveEngine(e.copy(enabled = true), key.trim()) } }) { Text("Save and use") }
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
            confirmButton = { TextButton(onClick = { confirmRemove = false; ai.removeEngine(e); onRemoved() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}
