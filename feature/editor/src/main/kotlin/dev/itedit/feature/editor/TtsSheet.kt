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
import androidx.compose.material3.Button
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
import dev.itedit.core.ai.CloudTts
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

    /** Renders the text online, or reuses the last render of exactly the same text, voice and style. */
    suspend fun renderCloud(): File? {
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
                    FilterChip(selected = cloud == null, onClick = { engine = "phone" }, label = { Text("Phone voices") })
                    FilterChip(selected = cloud == AiProvider.GEMINI, onClick = { engine = AiProvider.GEMINI.name }, label = { Text("Gemini (free)") })
                    FilterChip(selected = cloud == AiProvider.GROQ, onClick = { engine = AiProvider.GROQ.name }, label = { Text("Groq Arabic (free)") })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(if (cloud == null) synth.maxChars else 4000) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    label = { Text("What should the voice say?") },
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
                } else {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = text.isNotBlank() && !busy, onClick = {
                    error = null
                    if (cloud == null) synth.preview(text, voice, rate, pitch) else {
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
                }) { Text(if (busy && cloud != null) "Rendering…" else "▶ Listen") }
                Button(enabled = text.isNotBlank() && !busy, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val name = "Speech · " + text.trim().take(24)
                        val ref = if (cloud == null) synth.synthesize(text.trim(), voice, rate, pitch, name)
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
