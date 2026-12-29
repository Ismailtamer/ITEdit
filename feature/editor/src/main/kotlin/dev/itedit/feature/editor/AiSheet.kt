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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.itedit.core.ai.EngineSetup
import dev.itedit.core.ai.Languages
import kotlinx.coroutines.launch

/** AI tools (P3-02): caption cleanup and translation through the user's own free providers, plus their settings. */
/**
 * AI (P3-02b): three tabs so each screen stays short. Tools runs the jobs, Engines sets up providers from one
 * dropdown (fields appear only for the engine picked), Instructions holds the user's saved rules and glossary.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSheet(
    ai: CaptionAiController,
    onSilences: () -> Unit,
    onHighlights: () -> Unit,
    onFillers: () -> Unit,
    onTranscript: () -> Unit,
    onSearch: () -> Unit,
    onShorts: () -> Unit,
    onReframe: () -> Unit,
    onScript: () -> Unit,
    onQuran: () -> Unit,
    onImageGen: () -> Unit,
    onAnimate: () -> Unit,
    onCommand: () -> Unit,
    onDismiss: () -> Unit,
    startTab: Int = 0,
) {
    val state by ai.state.collectAsStateWithLifecycle()
    val saved by ai.settings.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    val added by ai.settings.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    val instructions by ai.settings.instructions.collectAsStateWithLifecycle(initialValue = null)
    val hasAddedEngines = added.any { it.engine.enabled && it.engine.kind == AddedEngine.Kind.TRANSLATION }
    val anyEngine = hasAddedEngines || saved.any { it.ready && it.config.provider.chat }
    var language by rememberSaveable { mutableStateOf("English") }
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var showTrends by remember { mutableStateOf(false) }
    var showTranslate by remember { mutableStateOf(false) }
    if (showTranslate) TranslateSheet(ai, saved, hasAddedEngines, language, { language = it }) { showTranslate = false }
    if (showTrends) TrendsSheet(ai.settings, onAdopted = {}, onDismiss = { showTrends = false })
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("AI", style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Tools", "Engines", "Instructions").forEachIndexed { i, label ->
                    SegmentedButton(tab == i, { tab = i }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
                }
            }
            when (tab) {
                1 -> EnginesTab(ai, saved, added)
                2 -> {
                    Text("Rules and a glossary sent with every caption and translation job.", style = MaterialTheme.typography.bodySmall)
                    InstructionsCard(ai.settings)
                }
                else -> {
                    if (!anyEngine) Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No AI engine set up yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Gemini is free and the best for Arabic: get a key, paste it, done. Tools marked \"on this phone\" work without one.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(onClick = { tab = 1 }) { Text("Set up an engine") }
                        }
                    }
                    SectionTitle("Captions")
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
                        Button(onClick = { showTranslate = true }, modifier = Modifier.fillMaxWidth()) { Text("Translate captions…") }
                        OutlinedButton(onClick = ai::suggestTitles, modifier = Modifier.fillMaxWidth()) { Text("Suggest titles from captions") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Instructions: ${instructions?.active?.name ?: "none"}",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { tab = 2 }) { Text("Change") }
                    }
                    SectionTitle("Styles and effects")
                    OutlinedButton(onClick = { showTrends = true }, modifier = Modifier.fillMaxWidth()) { Text("Update trending styles and effects") }
                    SectionTitle("Editing")
                    Button(onClick = onCommand, modifier = Modifier.fillMaxWidth()) { Text("Tell ITEdit what to do") }
                    OutlinedButton(onClick = onScript, modifier = Modifier.fillMaxWidth()) { Text("Script to rough cut") }
                    OutlinedButton(onClick = onQuran, modifier = Modifier.fillMaxWidth()) { Text("Quran verse captions (verified text)") }
                    OutlinedButton(onClick = onImageGen, modifier = Modifier.fillMaxWidth()) { Text("Generate image or sticker") }
                    OutlinedButton(onClick = onAnimate, modifier = Modifier.fillMaxWidth()) { Text("Describe an animation (Lottie sticker)") }
                    OutlinedButton(onClick = onSilences, modifier = Modifier.fillMaxWidth()) { Text("Remove silences (on this phone)") }
                    OutlinedButton(onClick = onHighlights, modifier = Modifier.fillMaxWidth()) { Text("Auto highlights from long footage (on this phone)") }
                    OutlinedButton(onClick = onTranscript, modifier = Modifier.fillMaxWidth()) { Text("Edit by text: delete words to cut the video") }
                    OutlinedButton(onClick = onSearch, modifier = Modifier.fillMaxWidth()) { Text("Search footage by words (Arabic or English)") }
                    OutlinedButton(onClick = onShorts, modifier = Modifier.fillMaxWidth()) { Text("Shorts: turn a long video into vertical clips") }
                    OutlinedButton(onClick = onFillers, modifier = Modifier.fillMaxWidth()) { Text("Cut filler words: um, uh (on this phone)") }
                    OutlinedButton(onClick = onReframe, modifier = Modifier.fillMaxWidth()) { Text("Auto-reframe, e.g. 16:9 to 9:16 (on this phone)") }
                    Text(
                        "Captions go only to the engines you turn on. You review every change before it is applied.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TranslateSheet(ai: CaptionAiController, saved: List<AiSettingsStore.Saved>, hasAdded: Boolean, language: String, onLanguage: (String) -> Unit, onDismiss: () -> Unit) {
    var from by rememberSaveable { mutableStateOf("") }
    // "" = default (Best for Arabic when Arabic is involved, else Auto), "auto", "arabic", "google" or a provider name.
    var pick by rememberSaveable { mutableStateOf("") }
    var newTrack by rememberSaveable { mutableStateOf(true) }
    var extra by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val engines = saved.filter { it.ready && it.config.provider.chat }.map { it.config.provider } +
        if (hasAdded) listOf(AiProvider.ADDED) else emptyList()
    val arabic = Languages.isArabic(language) || Languages.isArabic(from)
    val choice = pick.ifEmpty { if (arabic) "arabic" else "auto" }.let { c ->
        if (c in setOf("auto", "arabic", "google") || engines.any { it.name == c }) c else "auto"
    }
    val only = engines.firstOrNull { it.name == choice }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          // Options scroll; the Translate button below stays pinned so it is always visible.
          Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Translate captions", style = MaterialTheme.typography.titleLarge)
            Text("Works when the video mixes languages: each line is translated from whatever language it is in.", style = MaterialTheme.typography.bodySmall)
            if (ai.hasSelection) {
                Text("Only your selection: the selected captions, or the captions under the selected clips.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            LanguageField("From", from, auto = "Detect each line", onPick = { from = it })
            LanguageField("Into", language, auto = null, onPick = onLanguage)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Languages.COMMON.forEach { l -> FilterChip(Languages.find(language) == l, { onLanguage(l.name) }, label = { Text(l.name) }) }
            }
            Text("Also translate into (each gets its own caption track)", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Languages.COMMON.filter { it.name != language }.forEach { l ->
                    FilterChip(l.name in extra, { extra = if (l.name in extra) extra - l.name else extra + l.name }, label = { Text(l.name) })
                }
            }
            ChoiceDropdown(
                "Engine",
                listOf("arabic" to "Best for Arabic (recommended)", "auto" to "Auto (each engine in order)", "google" to "Google · on this phone, no key") +
                    engines.map { p -> p.name to if (p == AiProvider.ADDED) "Added engines" else EngineSetup.short(p) },
                choice,
            ) { pick = it }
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
            InstructionsPicker(ai.settings)
            val costly = if (choice == "arabic" || choice == "auto") engines.mapNotNull { it.cost } else listOfNotNull(only?.cost)
            costly.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keep the original captions (new track)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(newTrack, { newTrack = it })
            }
          }
            Button(
                onClick = {
                    fun go(lang: String, track: Boolean, ids: Set<String>?) = when (choice) {
                        "google" -> ai.translateOnDevice(lang, track, ids)
                        "arabic" -> ai.run(CaptionAi.Task.TRANSLATE, lang, track, from = from, order = AiRouter.BEST_FOR_ARABIC, ids = ids)
                        else -> ai.run(CaptionAi.Task.TRANSLATE, lang, track, only, from, ids = ids)
                    }
                    val more = extra.filter { it != language }
                    // Extra languages always keep the original: each is its own new track.
                    ai.queueMore(more.map { l -> { ids: Set<String> -> go(l, true, ids) } })
                    go(language, newTrack || more.isNotEmpty(), null)
                    onDismiss()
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
