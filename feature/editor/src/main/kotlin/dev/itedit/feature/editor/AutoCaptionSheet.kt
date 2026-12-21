package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.nl.translate.TranslateRemoteModel
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.SpeechEngine
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.CaptionPresets
import dev.itedit.core.whisper.SpeakerModels
import dev.itedit.core.whisper.WhisperModels
import kotlinx.coroutines.launch

/**
 * Auto captions (P3-01): pick a model and language, then whisper.cpp writes captions on the phone. Results are
 * ordinary caption clips: edit, restyle, move or delete them like any other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutoCaptionSheet(
    vm: EditorViewModel,
    onKeys: () -> Unit,
    onDismiss: () -> Unit,
    /** Multi-select: caption only these clips. Empty = the main track (and audio lanes when switched on). */
    clipIds: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val status by AutoCaptions.status.collectAsStateWithLifecycle()
    var installed by remember { mutableStateOf(WhisperModels.installed(context)) }
    var managing by remember { mutableStateOf(false) }
    if (managing) DownloadsDialog(onChanged = { installed = WhisperModels.installed(context) }, onDismiss = { managing = false })
    var model by rememberSaveable { mutableStateOf(installed.lastOrNull() ?: WhisperModels.Model.BASE) }
    var engine by rememberSaveable { mutableStateOf(SpeechEngine.WHISPER_LOCAL) }
    var language by rememberSaveable { mutableStateOf("auto") }
    var formalArabic by rememberSaveable { mutableStateOf(false) }
    var keepFillers by rememberSaveable { mutableStateOf(false) }
    var mixed by rememberSaveable { mutableStateOf(false) }
    var speakers by rememberSaveable { mutableStateOf(false) }
    var speakerCount by rememberSaveable { mutableStateOf(0) }
    var translateTargets by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var bilingualMode by rememberSaveable { mutableStateOf(BilingualMode.STACKED_BOTTOM) }
    var stylePresetId by rememberSaveable { mutableStateOf<String?>(null) }
    var script by rememberSaveable { mutableStateOf("") }
    val pickScript = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
            .getOrNull()?.let { script = it }
    }
    val store = remember { AiSettingsStore(context) }
    val addedEngines by store.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedKeys by store.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    val speechEngines = addedEngines.map { it.engine }.filter { it.enabled && it.kind == AddedEngine.Kind.SPEECH }
    val scope = rememberCoroutineScope()
    val savedEngineKeys = addedEngines.associate { it.engine.id to it.hasKey }
    var addedId by rememberSaveable { mutableStateOf<String?>(null) }
    val added = speechEngines.firstOrNull { it.id == addedId }
    val gemini = added == null && engine == SpeechEngine.GEMINI
    val running = status as? AutoCaptions.Status.Running
    val effectiveSpoken = if (formalArabic) "ar" else language
    // Allow switching between Arabic variants (e.g., Egyptian Arabic <-> Modern Standard Arabic).
    val availableTargets = WIZARD_TARGETS.filter {
        when {
            effectiveSpoken == "auto" -> true
            effectiveSpoken == "ar" -> !(formalArabic && it.target == "Arabic (Modern Standard)")
            else -> it.baseCode != effectiveSpoken
        }
    }
    val activeTargets = translateTargets.filter { picked -> availableTargets.any { it.target == picked } }
    val needsDownload = if (added != null) added.onPhone && !EngineFinder.modelFile(context, added).exists()
    else engine == SpeechEngine.WHISPER_LOCAL && model !in installed
    StudioSheetFrame(
        title = "Auto captions",
        onDismiss = onDismiss,
        footer = if (running != null) {
            { OutlinedButton(onClick = vm::cancelAutoCaptions, modifier = Modifier.fillMaxWidth()) { Text("Cancel") } }
        } else {
            {
                Button(
                    onClick = {
                        val plan = EditorViewModel.AutoCaptionWizardPlan(
                            targetLanguages = activeTargets,
                            bilingualMode = bilingualMode,
                            stylePresetId = stylePresetId,
                        ).takeUnless { it.isEmpty }
                        vm.startAutoCaptions(
                            engine, model, effectiveSpoken, false, keepFillers && fillersPossibleFor(added, engine, formalArabic, language),
                            mixedLanguages = mixed && (language == "auto" && !formalArabic && !gemini && (added != null || engine != SpeechEngine.GOOGLE_LOCAL)),
                            speakers = speakers && script.isBlank(), speakerCount = speakerCount, added = added, clipIds = clipIds, formalArabic = formalArabic,
                            wizardPlan = plan,
                            script = script.takeIf { it.isNotBlank() },
                        )
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            script.isNotBlank() && needsDownload -> "Download model and sync script"
                            script.isNotBlank() -> "Sync script to audio"
                            activeTargets.isNotEmpty() && needsDownload -> "Download model, caption & translate"
                            activeTargets.isNotEmpty() -> "Make captions & translate (${activeTargets.size})"
                            needsDownload -> "Download model and make captions"
                            else -> "Make captions"
                        },
                    )
                }
            }
        },
    ) {
            Text(
                if (clipIds.isEmpty()) "All video and audio clips. To caption only some, tap Select on the timeline first."
                else "Only the ${clipIds.size} selected items",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                if (added != null) {
                    if (added.onPhone) "Runs on this phone, also offline, with a model from ${added.source}. It downloads once (${added.approxMb} MB)."
                    else "Sends the clips' sound to ${added.name} (${added.baseUrl}), added from ${added.source}."
                } else if (engine == SpeechEngine.GOOGLE_LOCAL) {
                    "Android's own Google speech model, on this phone: no key, nothing uploaded. Pick the spoken language " +
                        "(it can't detect it; Auto uses the phone's language). Arabic needs a Gemini Nano phone."
                } else if (engine == SpeechEngine.WHISPER_LOCAL) {
                    "Runs on this phone, also offline. Nothing is uploaded. The first time, the speech model downloads once."
                } else {
                    "Sends the clips' sound to ${engine.label} with your own key (AI tools). Free tier limits apply."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (running != null) {
                ProgressLine(running.stage, running.percent.takeIf { it > 0 })
                return@StudioSheetFrame
            }
            // One dropdown with every transcription engine; an API key box shows for the one picked.
            fun status(e: SpeechEngine) = when {
                e.provider == null -> "on this phone"
                savedKeys.any { it.config.provider == e.provider && it.hasKey } -> "key saved"
                else -> "needs key"
            }
            val options = SpeechEngine.entries.map { "e:${it.name}" to "${it.label} (${status(it)})" } +
                speechEngines.map { "a:${it.id}" to "${it.name} (added, ${if (it.onPhone) "on this phone" else if (!it.needsKey || savedEngineKeys[it.id] == true) "online" else "needs key"})" }
            CaptionSection("Engine")
            ChoiceDropdown("Engine", options, if (added != null) "a:${added.id}" else "e:${engine.name}") { id ->
                if (id.startsWith("a:")) addedId = id.removePrefix("a:") else { engine = SpeechEngine.valueOf(id.removePrefix("e:")); addedId = null }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onDismiss(); onKeys() }) { Text("Add an engine from a GitHub link") }
                TextButton(onClick = { managing = true }) { Text("Downloaded models") }
            }
            val provider = if (added == null) engine.provider else null
            val savedProvider = savedKeys.firstOrNull { it.config.provider == provider }
            if (savedProvider != null && provider != null) EngineKeyBox(savedProvider.config.provider.name, savedProvider.config.provider.keyPage, savedProvider.hasKey) { key ->
                scope.launch { store.save(savedProvider.config.copy(enabled = true), key) }
            }
            val addedSaved = addedEngines.firstOrNull { it.engine.id == added?.id }
            if (addedSaved != null && addedSaved.engine.needsKey) EngineKeyBox("a:" + addedSaved.engine.id, addedSaved.engine.keyPage, addedSaved.hasKey) { key ->
                scope.launch { store.saveEngine(addedSaved.engine, key) }
            }
            if (added == null && engine == SpeechEngine.WHISPER_LOCAL) {
                Text("Model", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WhisperModels.Model.entries.forEach { m ->
                        val note = if (m in installed) "ready" else "${m.approxMb} MB"
                        FilterChip(selected = model == m, onClick = { model = m }, label = { Text("${m.label} · $note") })
                    }
                }
            }
            CaptionSection("Language and detection")
            Text("Language", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AutoCaptions.LANGUAGES.forEach { (code, name) ->
                    FilterChip(selected = language == code, onClick = { language = code }, label = { Text(name) })
                }
            }
            SwitchRow("Formal Arabic (Modern Standard)", formalArabic) { formalArabic = it }
            if (formalArabic && !gemini) {
                Text(
                    "Only AI engines that follow instructions (Gemini) turn dialect into formal Arabic; this engine writes what it hears in Arabic.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Gemini follows language switches by itself; Whisper picks one language per piece it hears.
            val mixedPossible = language == "auto" && !formalArabic && !gemini && (added != null || engine != SpeechEngine.GOOGLE_LOCAL)
            if (mixedPossible) SwitchRow("Video switches between languages (slower)", mixed) { mixed = it }
            CaptionSection("Speakers")
            SwitchRow("Tag speakers (Speaker 1, Speaker 2…)", speakers) { speakers = it }
            if (speakers && !gemini) {
                val ready = remember { SpeakerModels.installed(context) }
                Text(
                    "Found on this phone by voice${if (ready) "" else "; the speaker models (${SpeakerModels.APPROX_MB} MB) download once"}. " +
                        "How many people talk?",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0..5).forEach { n ->
                        FilterChip(selected = speakerCount == n, onClick = { speakerCount = n }, label = { Text(if (n == 0) "Auto" else "$n") })
                    }
                }
            }
            // Only Whisper (phone or Groq) takes the filler hint; it is English, so it would skew other languages.
            val whisper = added?.onPhone ?: (engine in setOf(SpeechEngine.WHISPER_LOCAL, SpeechEngine.GROQ))
            val fillersPossible = whisper && !formalArabic && language == "en"
            CaptionSection("Script (optional)")
            Text(
                "Already have the words? Paste or load them and ITEdit times each word to the sound, offline, keeping your spelling. " +
                    "It listens once with the engine above to find where each word is said. Works for one clip: tap Select first.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(script, { script = it }, Modifier.fillMaxWidth(), label = { Text("Script text") }, minLines = 2, maxLines = 6)
            Row {
                OutlinedButton(onClick = { pickScript.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream")) }) { Text("Load .txt / .srt / .vtt") }
                if (script.isNotEmpty()) TextButton(onClick = { script = "" }) { Text("Clear") }
            }
            CaptionSection("Extras")
            InstructionsPicker(store)
            if (fillersPossible) SwitchRow("Catch filler words (um, uh) so you can cut them", keepFillers) { keepFillers = it }
            CaptionSection("Translate & style (optional)")
            Text("Also translate to", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                availableTargets.forEach { t ->
                    val selected = t.target in activeTargets
                    FilterChip(
                        selected = selected,
                        onClick = { translateTargets = if (selected) translateTargets - t.target else translateTargets + t.target },
                        label = { Text(t.label) },
                    )
                }
            }
            if (activeTargets.isNotEmpty()) {
                Text(
                    "Translates right after captions finish using your AI engine, or Google on this phone offline.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Display", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = bilingualMode == BilingualMode.SINGLE,
                        onClick = { bilingualMode = BilingualMode.SINGLE },
                        label = { Text("1 Language") },
                    )
                    FilterChip(
                        selected = bilingualMode == BilingualMode.STACKED_BOTTOM,
                        onClick = { bilingualMode = BilingualMode.STACKED_BOTTOM },
                        label = { Text("2 Stacked") },
                    )
                }
            }
            Text("Style preset", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = stylePresetId == null,
                    onClick = { stylePresetId = null },
                    label = { Text("Default") },
                )
                WIZARD_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = stylePresetId == preset.id,
                        onClick = { stylePresetId = preset.id },
                        label = { Text(preset.name) },
                    )
                }
            }
    }
}

private fun fillersPossibleFor(added: AddedEngine?, engine: SpeechEngine, formalArabic: Boolean, language: String): Boolean {
    val whisper = added?.onPhone ?: (engine in setOf(SpeechEngine.WHISPER_LOCAL, SpeechEngine.GROQ))
    return whisper && !formalArabic && language == "en"
}

private data class WizardTarget(val label: String, val target: String, val baseCode: String)

private val WIZARD_TARGETS = listOf(
    WizardTarget("Arabic (MSA)", "Arabic (Modern Standard)", "ar"),
    WizardTarget("Arabic (Egyptian)", "Egyptian Arabic", "ar"),
    WizardTarget("English", "English", "en"),
    WizardTarget("French", "French", "fr"),
    WizardTarget("Spanish", "Spanish", "es"),
)

private val WIZARD_PRESET_IDS = listOf(
    "classic", "karaoke", "punch", "cloud", "box-word", "news", "minimal", "neon", "kashida", "kashida-gold",
)

private val WIZARD_PRESETS: List<CaptionPresets.Preset> =
    WIZARD_PRESET_IDS.mapNotNull { id -> CaptionPresets.ALL.firstOrNull { it.id == id } }

/** A heading that splits the auto-caption options into clear groups (engine, language, speakers, extras). */
@Composable
private fun CaptionSection(title: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Downloaded models with their sizes, each with Delete; a deleted model downloads again when next used. */
@Composable
private fun DownloadsDialog(onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var translation by remember { mutableStateOf<List<Pair<String, TranslateRemoteModel>>>(emptyList()) }
    LaunchedEffect(version) { translation = runCatching { GoogleTranslate.downloaded() }.getOrDefault(emptyList()) }
    fun changed() { version++; onChanged() }
    fun mb(bytes: Long) = "${(bytes + 524_288) / 1_048_576} MB"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Downloaded models") },
        text = {
            key(version) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val whisper = WhisperModels.installed(context)
                    val speakers = SpeakerModels.sizeBytes(context)
                    whisper.forEach { m ->
                        DownloadRow("Whisper ${m.label}", mb(WhisperModels.file(context, m).length())) { WhisperModels.delete(context, m); changed() }
                    }
                    if (speakers > 0) DownloadRow("Speaker tags", mb(speakers)) { SpeakerModels.delete(context); changed() }
                    translation.forEach { (name, model) ->
                        DownloadRow("Google translation: $name", "about 30 MB") { scope.launch { runCatching { GoogleTranslate.delete(model) }; changed() } }
                    }
                    if (whisper.isEmpty() && speakers == 0L && translation.isEmpty()) Text("Nothing downloaded yet.")
                    Text(
                        "Google's speech model is managed by Android (Settings > Google > AI core), not by ITEdit.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun DownloadRow(name: String, size: String, onDelete: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(size, style = MaterialTheme.typography.bodySmall)
        }
        DeleteButton(onClick = onDelete)
    }
}

/** The API key box for the picked engine: shown only when it needs a key. */
@Composable
private fun EngineKeyBox(id: String, keyPage: String?, hasKey: Boolean, onSave: (String) -> Unit) {
    var key by remember(id) { mutableStateOf("") }
    val uri = LocalUriHandler.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            key, { key = it },
            label = { Text(if (hasKey) "API key saved (type to replace)" else "API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { onSave(key.trim()); key = "" }, enabled = key.isNotBlank() && key.none { it.isWhitespace() }) { Text("Save") }
    }
    keyPage?.let { TextButton(onClick = { uri.openUri(it) }) { Text("Get a key") } }
}
