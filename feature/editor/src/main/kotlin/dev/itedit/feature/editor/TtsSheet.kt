package dev.itedit.feature.editor

import android.speech.tts.Voice
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import dev.itedit.core.media.SpeechSynth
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
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    val languages = voices.orEmpty().map { it.locale.displayName }.distinct()
    val shownLanguage = language ?: voice?.locale?.displayName

    StudioSheetFrame(
        title = "Text to speech",
        onDismiss = onDismiss,
        onReset = { rate = 1f; pitch = 1f },
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = text.isNotBlank(), onClick = { synth.preview(text, voice, rate, pitch) }) { Text("▶ Listen") }
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = text.isNotBlank() && !busy,
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val name = "Speech · " + text.trim().take(24)
                            val ref = synth.synthesize(text.trim(), voice, rate, pitch, name)
                            busy = false
                            if (ref == null) error = "The voice engine couldn't render that. Try another voice." else {
                                vm.addVoiceover(ref, playheadUs)
                                onDismiss()
                            }
                        }
                    },
                ) { Text(if (busy) "Rendering…" else "Add at playhead") }
            }
        },
    ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(synth.maxChars) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                textStyle = bidiTextStyle(MaterialTheme.typography.bodyMedium),
                label = { Text("What should the voice say?") },
            )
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
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
