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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.nl.translate.TranslateRemoteModel
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.LyricsLookup
import dev.itedit.core.ai.LyricsMatch
import dev.itedit.core.ai.LyricsRoute
import dev.itedit.core.ai.SpeechEngine
import dev.itedit.core.whisper.SpeakerModels
import dev.itedit.core.whisper.WhisperModels
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** Text of captions already on the project: a clue for finding a song's real lyrics. */
    heardText: String = "",
) {
    val context = LocalContext.current
    val status by AutoCaptions.status.collectAsStateWithLifecycle()
    var installed by remember { mutableStateOf(WhisperModels.installed(context)) }
    var managing by remember { mutableStateOf(false) }
    var tinyTick by remember { mutableStateOf(0) }
    var tinyPick by rememberSaveable { mutableStateOf("ar") }
    if (managing) DownloadsDialog(onChanged = { installed = WhisperModels.installed(context) }, onDismiss = { managing = false })
    var model by rememberSaveable { mutableStateOf(installed.lastOrNull() ?: WhisperModels.Model.BASE) }
    var engine by rememberSaveable { mutableStateOf(SpeechEngine.WHISPER_LOCAL) }
    var language by rememberSaveable { mutableStateOf("auto") }
    var formalArabic by rememberSaveable { mutableStateOf(false) }
    var keepFillers by rememberSaveable { mutableStateOf(false) }
    var mixed by rememberSaveable { mutableStateOf(false) }
    var speakers by rememberSaveable { mutableStateOf(false) }
    var speakerCount by rememberSaveable { mutableStateOf(0) }
    var script by rememberSaveable { mutableStateOf("") }
    var songMode by rememberSaveable { mutableStateOf(false) }
    var songHint by rememberSaveable { mutableStateOf("") }
    var listen by rememberSaveable { mutableStateOf(false) }
    var lookingUp by remember { mutableStateOf(false) }
    var lookupStep by remember { mutableStateOf("") }
    var lookupJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var lookupLinks by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var lookupNote by remember { mutableStateOf<String?>(null) }
    var lookupDetails by remember { mutableStateOf<List<String>>(emptyList()) }
    var showDetails by remember { mutableStateOf(false) }
    var foundSong by remember { mutableStateOf<dev.itedit.core.ai.LyricsLookup.Found?>(null) }
    val lookupScope = androidx.compose.runtime.rememberCoroutineScope()
    val pickScript = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
            .getOrNull()?.let { script = it }
    }
    val store = remember { AiSettingsStore(context) }
    val addedEngines by store.engines.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedKeys by store.saved.collectAsStateWithLifecycle(initialValue = emptyList())
    val speechEngines = addedEngines.map { it.engine }.filter { it.enabled && it.kind == AddedEngine.Kind.SPEECH }
    val savedEngineKeys = addedEngines.associate { it.engine.id to it.hasKey }
    var addedId by rememberSaveable { mutableStateOf<String?>(null) }
    val added = speechEngines.firstOrNull { it.id == addedId }
    val gemini = added == null && engine == SpeechEngine.GEMINI
    var chatting by remember { mutableStateOf(false) }
    var speechMode by rememberSaveable { mutableStateOf(false) }
    var searchWith by rememberSaveable { mutableStateOf("auto") }
    if (chatting) {
        val engines by produceState<SongEngines?>(null, searchWith) { value = songEngines(store).only(searchWith) }
        SongChatDialog(
            engines, speech = speechMode, clue = { songClue(vm, clipIds, listen, heardText, engines?.gemini).first },
            onUse = { foundSong = it; chatting = false }, onDismiss = { chatting = false },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val running = status as? AutoCaptions.Status.Running
            val mixedPossible = language == "auto" && !formalArabic && !gemini && (added != null || (engine != SpeechEngine.GOOGLE_LOCAL && engine != SpeechEngine.TINYASR))
            val whisper = added?.onPhone ?: (engine in setOf(SpeechEngine.WHISPER_LOCAL, SpeechEngine.GROQ))
            val fillersPossible = whisper && !formalArabic && language == "en"
            val songPossible = added?.onPhone ?: (engine == SpeechEngine.WHISPER_LOCAL)
        // Options scroll; the action button below stays pinned so it is always reachable.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Auto captions", style = MaterialTheme.typography.titleLarge)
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
                } else if (engine == SpeechEngine.TINYASR) {
                    "Small speech model (about 30 MB per language group, 75 languages, Apache-2.0), on this phone: nothing is uploaded. " +
                        "Pick the spoken language (it can't detect it). The model downloads the first time."
                } else if (engine == SpeechEngine.WHISPER_LOCAL) {
                    "Runs on this phone, also offline. Nothing is uploaded. The first time, the speech model downloads once."
                } else {
                    "Sends the clips' sound to ${engine.label} with your own key (AI tools). Free tier limits apply."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (running != null) {
                ProgressLine(running.stage, running.percent.takeIf { it > 0 })
                OutlinedButton(onClick = vm::cancelAutoCaptions, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                return@Column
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
            val addedSaved = addedEngines.firstOrNull { it.engine.id == added?.id }
            val needsKey = if (added != null) addedSaved?.let { it.engine.needsKey && !it.hasKey } == true
                else savedProvider != null && !savedProvider.hasKey
            if (needsKey) {
                Text("This engine needs an API key. All keys are kept in one place.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { onDismiss(); onKeys() }, modifier = Modifier.fillMaxWidth()) { Text("Set up key in AI > Engines") }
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
            if (added == null && engine == SpeechEngine.TINYASR) {
                // Add or remove TinyASR languages. Languages that share a model file (Spanish, Portuguese, Italian, English) share its download.
                val tiny = dev.itedit.core.whisper.TinyAsrModels
                val options = tiny.LANGUAGES.map { l ->
                    val ready = tinyTick >= 0 && tiny.installed(context, l.model)
                    l.code to "${l.name} · ${if (ready) "installed" else "${tiny.sizeMb(l.model)} MB"}"
                }
                CaptionSection("TinyASR languages")
                ChoiceDropdown("Add or remove a language", options, tinyPick) { tinyPick = it }
                val picked = tiny.LANGUAGES.first { it.code == tinyPick }
                val ready = tinyTick >= 0 && tiny.installed(context, picked.model)
                val shared = tiny.languagesOf(picked.model)
                Text(
                    (if (ready) "${picked.name} is on this phone (${tiny.sizeMb(picked.model)} MB)." else "${picked.name}: ${tiny.sizeMb(picked.model)} MB, downloads when you caption with it.") +
                        (if (shared.size > 1) " The same file serves ${shared.joinToString()}." else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (ready) {
                    TextButton(onClick = { tiny.delete(context, picked.model); tinyTick++ }) {
                        Text("Remove ${picked.name}" + if (shared.size > 1) " (and the languages sharing its file)" else "")
                    }
                } else {
                    TextButton(onClick = { language = picked.code }) { Text("Use ${picked.name}: it downloads on Start") }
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
            CaptionSection("Lyrics or script (optional): type them, find them online, or chat")
            Text(
                "Already have the words (lyrics or a speech)? Paste the whole text, or load it; each line becomes a caption, and ITEdit times each word to the sound, offline, keeping your spelling. " +
                    "It listens once with the engine above to find where each word is said. Works for one clip: tap Select first.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(script, { script = it }, Modifier.fillMaxWidth(), label = { Text("Lyrics / script text") }, minLines = 2, maxLines = 6)
            Row {
                OutlinedButton(onClick = { pickScript.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream")) }) { Text("Load .txt / .srt / .vtt") }
                if (script.isNotEmpty()) TextButton(onClick = { script = "" }) { Text("Clear") }
            }
            if (songPossible) {
                SwitchRow("Song mode (singing over music)", songMode) { songMode = it }
                if (songMode) Text(
                    "Cuts bass and drums, evens out loudness and, with lyrics above, tells the model what is sung. Best with the Small or larger model.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Gemini + Google Search: names the song and finds its published lyrics for the user to confirm.
            val geminiKey = savedKeys.any { it.config.provider == dev.itedit.core.ai.AiProvider.GEMINI && it.hasKey }
            val groqKey = savedKeys.any { it.config.provider == dev.itedit.core.ai.AiProvider.GROQ && it.hasKey }
            val tavilyKey = savedKeys.any { it.config.provider == dev.itedit.core.ai.AiProvider.TAVILY && it.hasKey }
            val anyKey = geminiKey || groqKey || tavilyKey
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!speechMode, { speechMode = false }, { Text("Song lyrics") })
                FilterChip(speechMode, { speechMode = true }, { Text("Speech") })
            }
            val services = listOfNotNull("auto" to "Auto", ("gemini" to "Gemini").takeIf { geminiKey }, ("groq" to "Groq").takeIf { groqKey }, ("tavily" to "Tavily").takeIf { tavilyKey })
            if (services.size > 2) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Search with", style = MaterialTheme.typography.bodySmall)
                services.forEach { (id, label) -> FilterChip(searchWith == id, { searchWith = id }, { Text(label) }) }
            }
            OutlinedTextField(songHint, { songHint = it }, Modifier.fillMaxWidth(), label = { Text(if (speechMode) "Speaker or title (optional clue)" else "Song or singer (optional clue)") }, singleLine = true)
            fun runLookup(withListening: Boolean) {
                lookingUp = true; lookupNote = null; lookupDetails = emptyList(); showDetails = false; lookupLinks = emptyList(); lookupStep = "Starting"
                if (withListening) listen = true
                lookupJob = lookupScope.launch {
                    val engines = songEngines(store).only(searchWith)
                    val (clue, listened) = songClue(vm, clipIds, listen || withListening, heardText, engines.gemini)
                    val out = findLyrics(engines, songHint, clue, listened, speechMode) { lookupStep = it }
                    foundSong = out.found
                    lookupLinks = out.links
                    if (out.found == null) {
                        lookupNote = if (engines.any) LyricsRoute.plainMiss(listenOffered = !(listen || withListening) && engines.gemini != null) else out.notes.first()
                        lookupDetails = if (engines.any) out.notes else emptyList()
                    }
                    lookingUp = false
                }
            }
            OutlinedButton(
                onClick = { runLookup(false) },
                enabled = !lookingUp && anyKey, modifier = Modifier.fillMaxWidth(),
            ) { Text(if (lookingUp) "Searching: $lookupStep…" else if (speechMode) "Find the speech text online" else "Find lyrics online") }
            if (lookingUp) OutlinedButton(onClick = { lookupJob?.cancel(); lookingUp = false }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            OutlinedButton(onClick = { chatting = true }, enabled = anyKey, modifier = Modifier.fillMaxWidth()) { Text(if (speechMode) "Chat about the speech" else "Chat about the song") }
            if (geminiKey) Row(Modifier.fillMaxWidth().clickable { listen = !listen }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(listen, { listen = it })
                Text("Also let Gemini listen to the first 30 s and look at two video frames (helps when the captions make no sense). This sends that audio and those frames to Google.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            }
            Text(
                if (anyKey) "Sends your clue and the rough caption text to Gemini (Google), Groq or Tavily (web search; Tavily's pages are read by your free AI engine), then the free LRCLIB lyrics database (the song name only, songs only). Audio and frames go only to Gemini, and only if you tick the box above. You confirm before anything is used."
                else "Needs a free Gemini, Groq or Tavily key. Set it up in AI > Engines.",
                style = MaterialTheme.typography.bodySmall,
            )
            lookupNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (lookupNote != null && !listen && geminiKey) OutlinedButton(onClick = { runLookup(true) }, enabled = !lookingUp, modifier = Modifier.fillMaxWidth()) {
                Text("Try again, letting Gemini listen (sends 30 s audio and 2 frames to Google)")
            }
            if (lookupNote != null) {
                // No model has to recite the text: open a page the search found (or a web search) and copy the words from it.
                val open = { url: String ->
                    runCatching {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                Text("Or open a page, copy the words, and paste them in the box above:", style = MaterialTheme.typography.bodySmall)
                lookupLinks.take(5).forEach { (title, url) -> TextButton(onClick = { open(url) }, modifier = Modifier.fillMaxWidth()) { Text(title, maxLines = 1) } }
                val q = java.net.URLEncoder.encode(songHint.ifBlank { heardText.take(80) } + if (speechMode) " نص" else " كلمات", "UTF-8")
                TextButton(onClick = { open("https://www.google.com/search?q=$q") }, modifier = Modifier.fillMaxWidth()) { Text("Search the web for it") }
            }
            if (lookupDetails.isNotEmpty()) {
                TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "Hide details" else "Details") }
                if (showDetails) Text(lookupDetails.joinToString("\n\n"), style = MaterialTheme.typography.bodySmall)
            }
            // Dependable free route for a Google AI plan: copy a ready question, ask in the Gemini app, paste the answer back.
            OutlinedButton(
                onClick = {
                    val q = LyricsRoute.appQuestion(songHint, heardText, speechMode)
                    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("ITEdit question", q))
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://gemini.google.com/app"))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Ask in Gemini app (copies the question)") }
            OutlinedButton(
                onClick = {
                    val pasted = (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    val lyrics = LyricsMatch.clean(pasted)
                    if (lyrics.isBlank()) lookupNote = "Nothing to paste yet: copy Gemini's answer first."
                    else foundSong = LyricsLookup.Found("", "", lyrics, via = LyricsRoute.Via.CLIPBOARD)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Paste Gemini app's answer") }
            foundSong?.let { main ->
                // The main result first; small arrows step through the other results (when the search found several).
                val options = listOf(main) + main.others
                var pick by remember(main) { mutableStateOf(0) }
                val f = options[pick]
                var edited by remember(f) { mutableStateOf(f.lyrics) }
                AlertDialog(
                    onDismissRequest = { foundSong = null },
                    title = { Text(if (speechMode) "Is this the speech?" else "Is this the song?") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (options.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { pick = (pick - 1 + options.size) % options.size }) { Text("◀") }
                                Text("Result ${pick + 1} of ${options.size}" + if (pick == 0) " (best match)" else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { pick = (pick + 1) % options.size }) { Text("▶") }
                            }
                            Text(listOf(f.title, f.artist).filter { it.isNotEmpty() }.joinToString(" - ").ifEmpty { "Unnamed song" }, style = MaterialTheme.typography.titleSmall)
                            f.via?.let { v -> Text("Found by: " + v.label, style = MaterialTheme.typography.bodySmall, color = if (v.fromWeb) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error) }
                            if (f.sources.isNotEmpty()) Text("From: " + f.sources.take(3).joinToString(", "), style = MaterialTheme.typography.bodySmall)
                            Text("Edit or delete lines to match the part that is sung.", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(edited, { edited = it }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 12)
                        }
                    },
                    confirmButton = { TextButton(onClick = { script = edited; songMode = true; foundSong = null }) { Text("Use these lyrics") } },
                    dismissButton = { TextButton(onClick = { foundSong = null }) { Text("Not this") } },
                )
            }
            CaptionSection("Extras")
            InstructionsPicker(store)
            if (fillersPossible) SwitchRow("Catch filler words (um, uh) so you can cut them", keepFillers) { keepFillers = it }
        }
            if (running == null) Button(
                onClick = {
                    vm.startAutoCaptions(
                        engine, model, if (formalArabic) "ar" else language, false, keepFillers && fillersPossible,
                        mixedLanguages = mixed && mixedPossible, speakers = speakers && script.isBlank(), speakerCount = speakerCount, added = added, clipIds = clipIds, formalArabic = formalArabic,
                        script = script.takeIf { it.isNotBlank() }, songMode = songMode && songPossible,
                    )
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                val needsDownload = if (added != null) added.onPhone && !EngineFinder.modelFile(context, added).exists()
                else engine == SpeechEngine.WHISPER_LOCAL && model !in installed
                Text(if (script.isNotBlank()) (if (needsDownload) "Download model and sync script" else "Sync script to audio") else if (needsDownload) "Download model and make captions" else "Make captions")
            }
        }
    }
}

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
