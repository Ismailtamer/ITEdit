package dev.itedit.feature.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.EngineSetup
import dev.itedit.core.ai.ImageGenAi
import kotlinx.coroutines.launch

/** Generate an image or sticker from a prompt with the user's own AI engines, then add it to the timeline. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageGenSheet(gen: ImageGenController, settings: AiSettingsStore, onDismiss: () -> Unit) {
    val state by gen.state.collectAsStateWithLifecycle()
    val saved by settings.imagePrompts.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var prompt by rememberSaveable { mutableStateOf("") }
    var sticker by rememberSaveable { mutableStateOf(true) }
    var engine by rememberSaveable { mutableStateOf("") } // "" = try each engine in order
    var model by rememberSaveable { mutableStateOf("") }
    val picked = ImageGenAi.PROVIDERS.firstOrNull { it.name == engine }
    LaunchedEffect(engine) { model = picked?.let { settings.imageModels()[it] }.orEmpty() }

    ModalBottomSheet(onDismissRequest = { gen.dismiss(); onDismiss() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Generate image or sticker", style = MaterialTheme.typography.titleLarge)
            Text(
                "Uses the engines you turned on in AI > Engines: Gemini (free tier), OpenRouter (free models), OpenAI or an added engine. " +
                    "The prompt goes only to them.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("Describe it") }, minLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(sticker, { sticker = true }, label = { Text("Sticker (clear background)") })
                FilterChip(!sticker, { sticker = false }, label = { Text("Image") })
            }
            ChoiceDropdown(
                "Engine", listOf("" to "Auto (each engine in order)") + ImageGenAi.PROVIDERS.map { it.name to if (it == AiProvider.ADDED) "Added engines" else EngineSetup.short(it) },
                engine,
            ) { engine = it }
            if (picked != null) {
                OutlinedTextField(
                    model, { model = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Image model") },
                    placeholder = { Text(ImageGenAi.defaultModel(picked).ifEmpty { "e.g. a name ending in :free" }) },
                )
            }
            when (val s = state) {
                is ImageGenController.State.Working -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = gen::dismiss) { Text("Cancel") }
                }
                is ImageGenController.State.Ready -> {
                    Image(s.picture.bitmap.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 280.dp))
                    Text("Made by ${s.picture.via}", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { gen.addToTimeline(); onDismiss() }, Modifier.fillMaxWidth()) { Text("Add to timeline") }
                    OutlinedButton(onClick = { scope.launch { settings.saveImagePrompt(prompt) } }, Modifier.fillMaxWidth()) { Text("Save this prompt") }
                }
                is ImageGenController.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
            if (state !is ImageGenController.State.Working) {
                Button(
                    onClick = {
                        scope.launch { if (picked != null) settings.setImageModel(picked, model) }
                        gen.generate(prompt, sticker, picked)
                    },
                    Modifier.fillMaxWidth(), enabled = prompt.isNotBlank(),
                ) { Text(if (state is ImageGenController.State.Ready) "Generate again" else "Generate") }
            }
            if (saved.isNotEmpty()) {
                Text("Saved prompts", style = MaterialTheme.typography.titleSmall)
                saved.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p, Modifier.weight(1f).clickable { prompt = p }, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { scope.launch { settings.removeImagePrompt(p) } }) { Text("Remove") }
                    }
                }
            }
        }
    }
}
