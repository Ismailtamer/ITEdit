package dev.itedit.feature.editor

import android.media.MediaPlayer
import android.speech.tts.Voice
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AiProvider
import android.net.Uri
import dev.itedit.core.ai.CloudTts
import dev.itedit.core.ai.Habibi
import dev.itedit.core.ai.Lahgtna
import dev.itedit.core.ai.MyVoice
import dev.itedit.core.ai.Silma
import dev.itedit.core.ai.MyVoiceIndex
import dev.itedit.core.ai.UrlGradioHttp
import dev.itedit.core.ai.ProviderConfig
import dev.itedit.core.ai.TtsResult
import dev.itedit.core.ai.UrlConnectionBytesTransport
import dev.itedit.core.media.SpeechFiles
import dev.itedit.core.media.SpeechSynth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Text to speech (N-04): the phone's own TTS voices (offline ones first) turn typed text into a normal audio clip
 * at the playhead, which can be trimmed, split, ducked or regenerated like any other clip.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TtsSheet(vm: EditorViewModel, playheadUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val synth = remember { SpeechSynth(context) }
    DisposableEffect(Unit) { onDispose { synth.shutdown() } }
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableFloatStateOf(1f) }
    var pitch by rememberSaveable { mutableFloatStateOf(1f) }
    var voices by remember { mutableStateOf<List<Voice>?>(null) }
    var voice by remember { mutableStateOf<Voice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (!synth.awaitReady()) { error = "This phone has no text-to-speech engine. Install Google Speech Services."; voices = emptyList(); return@LaunchedEffect }
        val all = synth.voices()
        voices = all
        val lang = Locale.getDefault().language
        voice = all.firstOrNull { it.locale.language == lang && !it.isNetworkConnectionRequired } ?: all.firstOrNull()
    }
    // Languages first, then voices of the chosen language, so the list stays short.
    var language by remember { mutableStateOf<String?>(null) }
    val languages = voices.orEmpty().map { it.locale.displayName }.distinct()
    val shownLanguage = language ?: voice?.locale?.displayName

    // Online engines (free tiers with the user's own keys): Gemini and Groq read Arabic far more naturally than most phone voices.
    var engine by rememberSaveable { mutableStateOf("phone") }
    var cloudVoice by rememberSaveable { mutableStateOf("") }
    var style by rememberSaveable { mutableStateOf("") }
    var configs by remember { mutableStateOf<List<ProviderConfig>>(emptyList()) }
    LaunchedEffect(Unit) { configs = vm.captionAi.settings.configs() }
    val cloud = CloudTts.PROVIDERS.firstOrNull { it.name == engine }
    val cloudVoices = cloud?.let { CloudTts.voices(it) }.orEmpty()
    val activeVoice = cloudVoices.firstOrNull { it.id == cloudVoice } ?: cloudVoices.firstOrNull()
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    DisposableEffect(Unit) { onDispose { player[0]?.release() } }
    var rendered by remember { mutableStateOf<Pair<String, File>?>(null) }

    // My voices: a sample you own, copied by Habibi-TTS (free, on the public Space or your own server).
    val mine = engine == "mine"
    val phone = cloud == null && !mine
    val store = remember { MyVoiceStore(context) }
    var book by remember { mutableStateOf(store.load()) }
    var myId by rememberSaveable { mutableStateOf("") }
    val myVoice = book.voices.firstOrNull { it.id == myId } ?: book.voices.firstOrNull()
    var adding by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var newRef by rememberSaveable { mutableStateOf("") }
    var newDialect by rememberSaveable { mutableStateOf(Habibi.DIALECTS.first()) }
    var consent by rememberSaveable { mutableStateOf(false) }
    // Lahgtna can also design a voice with no sample (gender, age, pitch), e.g. an elderly man or woman.
    var design by rememberSaveable { mutableStateOf(false) }
    var gender by rememberSaveable { mutableStateOf(Lahgtna.GENDERS[0]) }
    var age by rememberSaveable { mutableStateOf(Lahgtna.AGES[4]) }
    var voicePitch by rememberSaveable { mutableStateOf(Lahgtna.PITCHES[1]) }
    var designDialect by rememberSaveable { mutableStateOf(Habibi.DIALECTS.first()) }
    var sampleUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pickSample = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> sampleUri = uri?.toString() }

    /** Renders the text online, or reuses the last render of exactly the same text, voice and style. */
    suspend fun renderCloud(): File? {
        if (mine) {
            val lahgtna = book.engine == MyVoiceIndex.LAHGTNA
            val designed = lahgtna && design
            val v = myVoice
            if (!designed && v == null) { error = "Add a voice first"; return null }
            val key = "mine|${book.engine}|${if (designed) "$designDialect$gender$age$voicePitch" else v?.id}|${book.activeServer}|${text.trim()}"
            rendered?.takeIf { it.first == key && it.second.isFile }?.let { return it.second }
            val r = withContext(Dispatchers.IO) {
                if (designed) Lahgtna.design(UrlGradioHttp(), book.activeServer, designDialect, gender, age, voicePitch, text.trim())
                else {
                    val sample = store.sample(v!!) ?: return@withContext TtsResult.Failed("That voice's sample file is missing. Delete it and add it again.")
                    if (lahgtna) Lahgtna.clone(UrlGradioHttp(), book.activeServer, v, sample, text.trim())
                    else if (book.engine == MyVoiceIndex.SILMA) Silma.generate(UrlGradioHttp(), book.activeServer, v, sample, text.trim())
                    else Habibi.generate(UrlGradioHttp(), book.activeServer, v, sample, text.trim())
                }
            }
            return when (r) {
                is TtsResult.Failed -> { error = r.message; null }
                is TtsResult.Ok -> withContext(Dispatchers.IO) { SpeechFiles.save(context, r.wav) }.also { rendered = key to it }
            }
        }
        val c = cloud ?: return null
        val v = activeVoice ?: return null
        val cfg = configs.firstOrNull { it.provider == c } ?: ProviderConfig(c)
        val key = "$engine|${v.id}|$style|${text.trim()}"
        rendered?.takeIf { it.first == key && it.second.isFile }?.let { return it.second }
        val result = withContext(Dispatchers.IO) {
            when (val r = CloudTts.generate(UrlConnectionBytesTransport(), cfg, v.id, text.trim(), style)) {
                is TtsResult.Failed -> r.message to null
                is TtsResult.Ok -> null to SpeechFiles.save(context, r.wav)
            }
        }
        result.first?.let { error = it }
        return result.second?.also { rendered = key to it }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Text to speech", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = phone, onClick = { engine = "phone" }, label = { Text("Phone voices") })
                    FilterChip(selected = mine, onClick = { engine = "mine" }, label = { Text("My voices") })
                    FilterChip(selected = cloud == AiProvider.GEMINI, onClick = { engine = AiProvider.GEMINI.name }, label = { Text("Gemini (free)") })
                    FilterChip(selected = cloud == AiProvider.GROQ, onClick = { engine = AiProvider.GROQ.name }, label = { Text("Groq Arabic (free)") })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(if (phone) synth.maxChars else 4000) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    label = { Text("What should the voice say?") },
                )
                if (mine) MyVoicesPanel(
                    book = book, selected = myVoice, adding = adding,
                    onSelect = { myId = it.id }, onAdd = { adding = true },
                    onDelete = { v -> store.remove(v); book = store.load() },
                    onServer = { store.setServer(it); book = store.load() },
                    onEngine = { store.setEngine(it); book = store.load() },
                    design = design, onDesign = { design = it }, gender = gender, onGender = { gender = it },
                    age = age, onAge = { age = it }, pitch = voicePitch, onPitch = { voicePitch = it },
                    designDialect = designDialect, onDesignDialect = { designDialect = it },
                    newName = newName, onName = { newName = it.take(40) }, newRef = newRef, onRef = { newRef = it.take(300) },
                    newDialect = newDialect, onDialect = { newDialect = it }, consent = consent, onConsent = { consent = it },
                    hasSample = sampleUri != null, onPick = { pickSample.launch(arrayOf("audio/*")) },
                )
                if (cloud != null) {
                    val cfg = configs.firstOrNull { it.provider == cloud }
                    if (cfg?.usable != true) {
                        Text("Turn on ${cloud.label.substringBefore(" (")} and add its free key in AI settings first.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        cloudVoices.forEach { v -> FilterChip(selected = v.id == activeVoice?.id, onClick = { cloudVoice = v.id }, label = { Text(v.label) }) }
                    }
                    if (cloud == AiProvider.GEMINI) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CloudTts.STYLES.forEach { (label, line) -> FilterChip(selected = style == line, onClick = { style = if (style == line) "" else line }, label = { Text(label) }) }
                        }
                        OutlinedTextField(
                            value = style, onValueChange = { style = it.take(200) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Style (optional, a hint the voice may not follow)") },
                        )
                    }
                    Text(
                        "Free tier limits apply. Voices that sound old depend on the style hint and are not guaranteed.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (phone) {
                    if (voices == null) Text("Loading voices…", style = MaterialTheme.typography.bodySmall)
                    if (languages.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            languages.forEach { l ->
                                FilterChip(selected = l == shownLanguage, onClick = {
                                    language = l
                                    voice = voices.orEmpty().firstOrNull { it.locale.displayName == l && !it.isNetworkConnectionRequired }
                                        ?: voices.orEmpty().firstOrNull { it.locale.displayName == l }
                                }, label = { Text(l) })
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            voices.orEmpty().filter { it.locale.displayName == shownLanguage }.forEachIndexed { i, v ->
                                val label = "Voice ${i + 1}" + if (v.isNetworkConnectionRequired) " (online)" else ""
                                FilterChip(selected = v == voice, onClick = { voice = v }, label = { Text(label) })
                            }
                        }
                    }
                    Text("Speed ${"%.2f".format(rate)}x", style = MaterialTheme.typography.labelMedium)
                    Slider(value = rate, onValueChange = { rate = it }, valueRange = 0.5f..2f)
                    Text("Pitch ${"%.2f".format(pitch)}", style = MaterialTheme.typography.labelMedium)
                    Slider(value = pitch, onValueChange = { pitch = it }, valueRange = 0.5f..2f)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            // Pinned below the scrolling settings so the actions are always reachable.
            if (mine && adding) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { adding = false; error = null }) { Text("Cancel") }
                Button(onClick = {
                    val problem = MyVoiceIndex.problem(newName, newRef, consent, sampleUri != null, needsText = book.engine == MyVoiceIndex.HABIBI)
                    if (problem != null) { error = problem; return@Button }
                    val v = store.add(newName, newDialect, newRef, Uri.parse(sampleUri.orEmpty()))
                    if (v == null) { error = "Couldn't read that sample (audio under 8 MB)."; return@Button }
                    book = store.load(); myId = v.id
                    newName = ""; newRef = ""; consent = false; sampleUri = null; adding = false; error = null
                }) { Text("Save voice") }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = text.isNotBlank() && !busy, onClick = {
                    error = null
                    if (phone) synth.preview(text, voice, rate, pitch) else {
                        busy = true
                        scope.launch {
                            val file = renderCloud()
                            busy = false
                            if (file != null) {
                                player[0]?.release()
                                val mp = MediaPlayer()
                                player[0] = runCatching { mp.apply { setDataSource(file.path); prepare(); start() } }.getOrElse { mp.release(); null }
                                if (player[0] == null) error = "Couldn't play the preview. Try Add at playhead instead."
                            }
                        }
                    }
                }) { Text(if (busy && !phone) "Rendering…" else "▶ Listen") }
                Button(enabled = text.isNotBlank() && !busy, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val name = "Speech · " + text.trim().take(24)
                        val ref = if (phone) synth.synthesize(text.trim(), voice, rate, pitch, name)
                        else renderCloud()?.let { SpeechFiles.toMedia(context, it, name) }
                        busy = false
                        if (ref == null) { if (error == null) error = "The voice engine couldn't render that. Try another voice." } else {
                            vm.addVoiceover(ref, playheadUs)
                            onDismiss()
                        }
                    }
                }) { Text(if (busy) "Rendering…" else "Add at playhead") }
            }
        }
    }
}

/** The My voices part of the TTS sheet: saved voices, the server address and the add-a-voice form. */
@Composable
private fun MyVoicesPanel(
    book: dev.itedit.core.ai.MyVoiceBook, selected: MyVoice?, adding: Boolean,
    onSelect: (MyVoice) -> Unit, onAdd: () -> Unit, onDelete: (MyVoice) -> Unit, onServer: (String) -> Unit, onEngine: (String) -> Unit,
    design: Boolean, onDesign: (Boolean) -> Unit, gender: String, onGender: (String) -> Unit, age: String, onAge: (String) -> Unit,
    pitch: String, onPitch: (String) -> Unit, designDialect: String, onDesignDialect: (String) -> Unit,
    newName: String, onName: (String) -> Unit, newRef: String, onRef: (String) -> Unit,
    newDialect: String, onDialect: (String) -> Unit, consent: Boolean, onConsent: (Boolean) -> Unit,
    hasSample: Boolean, onPick: () -> Unit,
) {
    var server by remember(book.activeServer) { mutableStateOf(book.activeServer) }
    val lahgtna = book.engine == MyVoiceIndex.LAHGTNA
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = book.engine == MyVoiceIndex.HABIBI, onClick = { onEngine(MyVoiceIndex.HABIBI) }, label = { Text("Habibi") })
            FilterChip(selected = book.engine == MyVoiceIndex.SILMA, onClick = { onEngine(MyVoiceIndex.SILMA) }, label = { Text("SILMA (formal Arabic)") })
            FilterChip(selected = lahgtna, onClick = { onEngine(MyVoiceIndex.LAHGTNA) }, label = { Text("Lahgtna (13 dialects)") })
        }
        if (lahgtna && !adding) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = design, onCheckedChange = onDesign)
                Text("Design a voice instead of copying a sample", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (lahgtna && design && !adding) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Lahgtna.GENDERS.forEach { g -> FilterChip(selected = g == gender, onClick = { onGender(g) }, label = { Text(g.substringBefore(" /")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Lahgtna.AGES.forEach { a -> FilterChip(selected = a == age, onClick = { onAge(a) }, label = { Text(a.substringBefore(" /")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Lahgtna.PITCHES.forEach { pt -> FilterChip(selected = pt == pitch, onClick = { onPitch(pt) }, label = { Text(pt.substringBefore(" Pitch")) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Habibi.DIALECTS.forEach { d -> FilterChip(selected = d == designDialect, onClick = { onDesignDialect(d) }, label = { Text(d.substringBefore(" (")) }) }
            }
            Text("No sample needed. Each piece of long text may sound a little different. Arabic with diacritics works best.", style = MaterialTheme.typography.bodySmall)
        } else if (adding) {
            OutlinedTextField(newName, onName, Modifier.fillMaxWidth(), label = { Text("Voice name") }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Habibi.DIALECTS.forEach { d -> FilterChip(selected = d == newDialect, onClick = { onDialect(d) }, label = { Text(d.substringBefore(" (")) }) }
            }
            OutlinedButton(onClick = onPick) { Text(if (hasSample) "Sample picked (tap to change)" else "Pick a 10–30 s audio sample") }
            OutlinedTextField(newRef, onRef, Modifier.fillMaxWidth().heightIn(min = 72.dp), label = { Text(if (book.engine != MyVoiceIndex.HABIBI) "What the sample says (optional, this engine can transcribe it; Habibi needs it)" else "Exactly what the sample says") })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = consent, onCheckedChange = onConsent)
                Text("This is my own voice, or the speaker agreed to a synthetic copy.", style = MaterialTheme.typography.bodySmall)
            }
            if (book.engine == MyVoiceIndex.SILMA) Text("SILMA works best with a sample under about 8 seconds.", style = MaterialTheme.typography.bodySmall)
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
            label = { Text("${book.engine.replaceFirstChar { it.uppercase() }} server (public Space, or your own PC or Colab)") },
            trailingIcon = { TextButton(onClick = { onServer(Habibi.normalizeServer(server)) }, enabled = server.isNotBlank() && server != book.activeServer) { Text("Save") } },
        )
        Text("Free, but the shared Space can queue for minutes. Results vary with the sample.", style = MaterialTheme.typography.bodySmall)
    }
}
