package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.CloudTts
import dev.itedit.core.ai.ProviderConfig
import dev.itedit.core.ai.TtsResult
import dev.itedit.core.ai.UrlConnectionBytesTransport
import dev.itedit.core.ai.UrlGradioHttp
import dev.itedit.core.ai.VoiceEngines
import dev.itedit.core.media.SpeechFiles
import dev.itedit.core.media.SpeechSynth
import dev.itedit.core.project.Dubbing
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.TrackKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Auto dubbing: translate a caption track (free, on this phone), fix the lines by hand, pick a voice per speaker, and the
 * voice is placed on its own audio lane at each line's time. Finished lines are kept on disk, so a stopped or failed run
 * continues where it stopped. Lines too long for their time are listed before anything is added.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DubSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val doc = vm.state.collectAsState().value.document
    val tracks = doc?.timeline?.tracks.orEmpty().filter { it.kind == TrackKind.SUBTITLE && it.clips.isNotEmpty() }
    var pickedTrack by rememberSaveable { mutableStateOf("") }
    val trackId = pickedTrack.ifEmpty { tracks.firstOrNull()?.id.orEmpty() }
    val lines = remember(trackId) { doc?.let { Dubbing.lines(it, trackId) }.orEmpty() }
    val texts = remember(trackId) { mutableStateListOf<String>().apply { addAll(lines.map { it.text }) } }
    val speakers = lines.map { it.speaker.orEmpty() }.distinct()

    var language by rememberSaveable { mutableStateOf("") }
    var engine by rememberSaveable { mutableStateOf(AiProvider.GEMINI.name) }
    val voiceFor = remember { mutableStateMapOf<String, String>() }
    var configs by remember { mutableStateOf<List<ProviderConfig>>(emptyList()) }
    LaunchedEffect(Unit) { configs = vm.captionAi.settings.configs() }
    val cloud = CloudTts.PROVIDERS.firstOrNull { it.name == engine }
    val cloudVoices = cloud?.let { CloudTts.voices(it) }.orEmpty()
    var duck by rememberSaveable { mutableStateOf("lower") }
    var addCaptions by rememberSaveable { mutableStateOf(true) }

    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf<List<Dubbing.Take>?>(null) }
    var tooLong by remember { mutableStateOf<List<Int>>(emptyList()) }
    val busy = job?.isActive == true
    val synth = remember { SpeechSynth(context) }
    DisposableEffect(Unit) { onDispose { synth.shutdown() } }

    /** The translated lines as a new caption track above the original (kept below it), when asked for and changed. */
    fun captionStep(): (dev.itedit.core.project.ProjectDocument) -> dev.itedit.core.project.ProjectDocument {
        if (!addCaptions || texts.toList() == lines.map { it.text }) return { it }
        val said = texts.toList()
        return { d -> Dubbing.addTranslatedTrack(d, trackId, "s-" + java.util.UUID.randomUUID().toString().take(8), lines, said) { java.util.UUID.randomUUID().toString() } }
    }

    /** One line's speech as a project audio file; null with [error] set when the voice fails. */
    suspend fun render(text: String, speaker: String): MediaRef? {
        if (engine == "phone") {
            val code = GoogleTranslate.code(language)
            synth.awaitReady()
            val all = synth.voices()
            val voice = all.firstOrNull { it.locale.language == code && !it.isNetworkConnectionRequired }
                ?: all.firstOrNull { it.locale.language == code } ?: all.firstOrNull { it.locale.language == Locale.getDefault().language }
            return synth.synthesize(text, voice, 1f, 1f, "Dub").also { if (it == null) error = "The phone voice couldn't read a line" }
        }
        val c = cloud
        val voiceId = if (c != null) (voiceFor[speaker] ?: cloudVoices.firstOrNull()?.id.orEmpty()) else "mine"
        val key = MessageDigest.getInstance("SHA-1").digest("$engine|$voiceId|$text".toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(File(context.filesDir, "dub").apply { mkdirs() }, "$key.wav")
        if (!file.isFile) {
            val result = withContext(Dispatchers.IO) {
                if (c != null) {
                    val cfg = configs.firstOrNull { it.provider == c } ?: ProviderConfig(c)
                    CloudTts.generate(UrlConnectionBytesTransport(), cfg, voiceId, text, "")
                } else {
                    val book = MyVoiceStore(context).load()
                    val e = book.active
                    val v = book.voices.firstOrNull()
                    if (e.noSample) VoiceEngines.speakStyled(UrlGradioHttp(), e, book.activeServer, e.styles.firstOrNull()?.caption.orEmpty(), text)
                    else if (v == null) TtsResult.Failed("Add a voice in My voices first")
                    else {
                        val sample = MyVoiceStore(context).sample(v) ?: return@withContext TtsResult.Failed("That voice's sample file is missing")
                        VoiceEngines.generate(UrlGradioHttp(), e, book.activeServer, v, sample, text)
                    }
                }
            }
            when (result) {
                is TtsResult.Failed -> { error = result.message; return null }
                is TtsResult.Ok -> withContext(Dispatchers.IO) { file.writeBytes(result.wav) }
            }
            // Free tiers allow only a few requests a minute.
            delay(if (c == AiProvider.GROQ) 3_100L else 1_500L)
        }
        return SpeechFiles.toMedia(context, file, "Dub")
    }

    fun translate() {
        error = null
        job = scope.launch {
            status = "Translating…"
            try {
                val out = GoogleTranslate.translate(texts.toList(), language) { i -> status = "Translating ${i + 1} of ${texts.size}" }
                out.forEachIndexed { i, t -> texts[i] = t }
                status = "Translated. Check the lines, then make the dub."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Translation failed"; status = ""
            }
        }
    }

    fun makeDub() {
        error = null; ready = null; tooLong = emptyList()
        job = scope.launch {
            try {
                val spoken = lines.indices.filter { texts[it].isNotBlank() }
                val refs = ArrayList<MediaRef>()
                for ((n, i) in spoken.withIndex()) {
                    status = "Line ${n + 1} of ${spoken.size}"
                    refs += render(texts[i].trim(), lines[i].speaker.orEmpty()) ?: run { status = "Stopped at line ${n + 1}. Tap again to continue from there."; return@launch }
                }
                val cues = spoken.map { lines[it] }
                val fits = Dubbing.fitAll(cues, refs.map { it.durationUs })
                val takes = refs.zip(fits) { r, f -> Dubbing.Take(r, f) }
                val cut = fits.indices.filter { fits[it].cut }.map { spoken[it] + 1 }
                if (cut.isEmpty()) {
                    vm.addDub(takes, duckVolume(duck), captionStep()); onDismiss()
                } else { ready = takes; tooLong = cut; status = "" }
            } catch (e: CancellationException) {
                status = "Stopped. Finished lines are kept."; throw e
            }
        }
    }

    ModalBottomSheet(onDismissRequest = { job?.cancel(); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Dub into another language", style = MaterialTheme.typography.titleMedium)
                if (tracks.isEmpty()) {
                    Text("Make auto captions first. The dub follows the caption lines and their timing.")
                } else {
                    if (tracks.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tracks.forEachIndexed { i, t -> FilterChip(selected = t.id == trackId, enabled = !busy, onClick = { pickedTrack = t.id }, label = { Text("Captions ${i + 1}") }) }
                    }
                    OutlinedTextField(
                        value = language, onValueChange = { language = it.take(30) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Dub language (for example English)") },
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Arabic", "English", "French", "Spanish", "German", "Turkish").forEach { l ->
                            FilterChip(selected = language == l, enabled = !busy, onClick = { language = l }, label = { Text(l) })
                        }
                    }
                    OutlinedButton(enabled = !busy && language.isNotBlank() && texts.isNotEmpty() && GoogleTranslate.code(language) != null, onClick = ::translate) {
                        Text("Translate the lines (free, on this phone)")
                    }
                    Text("Verse captions are never translated or dubbed. Edit any line below before it is spoken.", style = MaterialTheme.typography.bodySmall)
                    texts.forEachIndexed { i, t ->
                        OutlinedTextField(
                            value = t, onValueChange = { texts[i] = it.take(400); ready = null }, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                            label = { Text("Line ${i + 1}" + (lines[i].speaker?.let { " · $it" } ?: "")) },
                            isError = (i + 1) in tooLong,
                        )
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = engine == "phone", enabled = !busy, onClick = { engine = "phone" }, label = { Text("Phone voice") })
                        FilterChip(selected = engine == "mine", enabled = !busy, onClick = { engine = "mine" }, label = { Text("My voices") })
                        FilterChip(selected = cloud == AiProvider.GEMINI, enabled = !busy, onClick = { engine = AiProvider.GEMINI.name }, label = { Text("Gemini (free)") })
                        FilterChip(selected = cloud == AiProvider.GROQ, enabled = !busy, onClick = { engine = AiProvider.GROQ.name }, label = { Text("Groq Arabic (free)") })
                    }
                    if (cloud != null) {
                        if (configs.firstOrNull { it.provider == cloud }?.usable != true) {
                            Text("Turn on ${cloud.label.substringBefore(" (")} and add its free key in AI settings first.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        // A different voice for each speaker the captions name.
                        speakers.forEach { who ->
                            Text(if (who.isEmpty()) "Voice" else "Voice for $who", style = MaterialTheme.typography.labelMedium)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                cloudVoices.forEach { v ->
                                    val chosen = (voiceFor[who] ?: cloudVoices.firstOrNull()?.id) == v.id
                                    FilterChip(selected = chosen, enabled = !busy, onClick = { voiceFor[who] = v.id }, label = { Text(v.label) })
                                }
                            }
                        }
                    }
                    Text("Original sound", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("mute" to "Mute", "lower" to "Lower", "keep" to "Keep").forEach { (k, l) ->
                            FilterChip(selected = duck == k, enabled = !busy, onClick = { duck = k }, label = { Text(l) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = addCaptions, enabled = !busy, onClick = { addCaptions = !addCaptions }, label = { Text("Also add the new lines as captions") })
                    }
                    Text("The new captions go on a track above; the original captions stay below it.", style = MaterialTheme.typography.bodySmall)
                    Text("A line that doesn't fit its time runs into the pause after it, then speeds up a little. Free voices have request limits, so long videos take a while.", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            if (tooLong.isNotEmpty()) Text(
                "Lines ${tooLong.joinToString(", ")} are too long for their time and would be cut. Shorten them and make the dub again (finished lines are kept), or add it as it is.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            // Pinned below the scrolling settings so the actions are always reachable.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) OutlinedButton(onClick = { job?.cancel(); job = null }) { Text("Cancel") }
                else OutlinedButton(onClick = onDismiss) { Text("Close") }
                val pending = ready
                if (pending != null) {
                    Button(enabled = !busy, onClick = { vm.addDub(pending, duckVolume(duck), captionStep()); onDismiss() }) { Text("Add anyway") }
                } else {
                    Button(enabled = !busy && lines.isNotEmpty() && (engine == "phone" && language.isNotBlank() || engine != "phone"), onClick = ::makeDub) {
                        Text(if (busy) "Working…" else "Make the dub")
                    }
                }
            }
        }
    }
}

private fun duckVolume(choice: String): Float? = when (choice) { "mute" -> 0f; "lower" -> 0.2f; else -> null }
