package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AddOn
import dev.itedit.core.ai.AddOnGroup
import dev.itedit.core.ai.AddOns
import dev.itedit.core.ai.CobaltPlugin
import dev.itedit.core.ai.Gradio
import dev.itedit.core.ai.StockClips
import dev.itedit.core.ai.VoiceEngines
import dev.itedit.core.ytdlp.YtDlpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Add-ons and connectors: outside tools and repos ITEdit calls as services from any project (not just their content).
 * Each card says what it adds, links the original project, and holds its setup. The list comes from [AddOns].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddOnsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AiSettingsStore(context) }
    val voices = remember { MyVoiceStore(context) }
    val scope = rememberCoroutineScope()
    var book by remember { mutableStateOf(voices.load()) }
    var cobalt by remember { mutableStateOf(emptyMap<String, String>()) }
    var ytdlpNote by remember { mutableStateOf<String?>(null) }
    var showGoogleAi by remember { mutableStateOf(false) }
    if (showGoogleAi) GoogleAiSheet(onDismiss = { showGoogleAi = false }, onBringBack = null)
    LaunchedEffect(Unit) {
        cobalt = withContext(Dispatchers.IO) { CobaltPlugin.fields.associate { it.id to store.pluginSetting(CobaltPlugin.id, it.id) } }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add-ons and connectors", style = MaterialTheme.typography.titleLarge)
            Text("Outside tools whose features work inside any project. Nothing runs until you use it.", style = MaterialTheme.typography.bodySmall)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Google AI (Flow, Flow Music, Gemini)", style = MaterialTheme.typography.titleSmall)
                    Text("Shortcuts to Google's apps with your own account. Also in the editor under Add media > Google AI.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ showGoogleAi = true }) { Text("Open shortcuts") }
                }
            }
            AddOnGroup.entries.forEach { g ->
                Text(g.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                AddOns.inGroup(g).forEach { a ->
                    AddOnCard(a) {
                        when (a.id) {
                            AddOns.COBALT.id -> CobaltPlugin.fields.forEach { f ->
                                var v by remember(cobalt) { mutableStateOf(cobalt[f.id].orEmpty()) }
                                OutlinedTextField(
                                    v, { v = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(f.label) },
                                    visualTransformation = if (f.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                                    trailingIcon = {
                                        TextButton({ scope.launch { withContext(Dispatchers.IO) { store.savePluginSetting(CobaltPlugin.id, f.id, v.trim()) } } }) { Text("Save") }
                                    },
                                )
                            }
                            AddOns.YTDLP.id -> {
                                TextButton({
                                    ytdlpNote = "Updating..."
                                    scope.launch {
                                        ytdlpNote = withContext(Dispatchers.IO) { runCatching { YtDlpEngine.update(context) }.getOrElse { it.message ?: "Update failed" } }
                                    }
                                }) { Text("Update yt-dlp") }
                                ytdlpNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                Text("Use it from Add media > From link.", style = MaterialTheme.typography.bodySmall)
                            }
                            AddOns.PEXELS.id, AddOns.PIXABAY.id -> StockKeySetup(StockClips.Provider.valueOf(a.id.uppercase()), store)
                            AddOns.OPENVERSE.id -> Text("Use it from the Music sheet in any project.", style = MaterialTheme.typography.bodySmall)
                            AddOns.EARSHOT.id -> Text("Use it from the Music sheet > Sound effects > Earshot chip. Type words like \"door shut\".", style = MaterialTheme.typography.bodySmall)
                            AddOns.REAL_SFX.id -> Text("Use it on a video clip: Scenes & match > Scan clip > Add sound design.", style = MaterialTheme.typography.bodySmall)
                            else -> book.engines.firstOrNull { it.id == a.id }?.let { e ->
                                var server by remember(book) { mutableStateOf(book.serverFor(e)) }
                                OutlinedTextField(
                                    server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server (public Space, or your own PC or Colab)") },
                                    trailingIcon = {
                                        TextButton({ voices.setServerFor(e.id, Gradio.normalizeServer(server)); book = voices.load() }, enabled = server.isNotBlank() && server != book.serverFor(e)) { Text("Save") }
                                    },
                                )
                                Text("Use it from Text to speech > My voices.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddOnCard(a: AddOn, setup: @Composable () -> Unit) {
    val uri = LocalUriHandler.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.name, style = MaterialTheme.typography.titleSmall)
            Text(a.about, style = MaterialTheme.typography.bodySmall)
            Row { TextButton({ uri.openUri(a.repo) }) { Text("Original project") } }
            if (a.license.isNotBlank()) Text("Licence: ${a.license}", style = MaterialTheme.typography.labelSmall)
            setup()
        }
    }
}

/** Key entry for a stock-clip provider, with the steps to get the free key. Without a key the Stock clips sheet shows the same steps. */
@Composable
private fun StockKeySetup(p: StockClips.Provider, store: AiSettingsStore) {
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    LaunchedEffect(p) { saved = store.musicKey(p.name).isNotBlank() }
    Text(if (saved) "Key saved on this phone. Use it from Stock clips in the editor's tool rail." else "No key yet. ${p.steps}", style = MaterialTheme.typography.bodySmall)
    TextButton({ uri.openUri(p.keyPage) }) { Text("Get the free key") }
    OutlinedTextField(
        key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (saved) "Replace key" else "Key") },
        visualTransformation = PasswordVisualTransformation(),
        trailingIcon = { TextButton({ scope.launch { store.saveMusicKey(p.name, key); key = ""; saved = store.musicKey(p.name).isNotBlank() } }, enabled = key.isNotBlank()) { Text("Save") } },
    )
}
