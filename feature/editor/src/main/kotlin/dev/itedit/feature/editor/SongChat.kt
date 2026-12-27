package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.itedit.core.ai.LyricsRoute
import dev.itedit.core.ai.LyricsLookup
import dev.itedit.core.ai.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A small chat with Gemini (Google Search) to pin down a song and its lyrics: type what you know, correct it in
 * follow-ups, and when it offers lyrics, take them. Only the typed messages and [clue] go to Google.
 */
@Composable
internal fun SongChatDialog(
    engines: SongEngines?,
    speech: Boolean = false,
    clue: suspend () -> String,
    onUse: (LyricsLookup.Found) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val turns = remember { mutableStateListOf<LyricsLookup.Turn>() }
    var offered by remember { mutableStateOf<LyricsLookup.Found?>(null) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var cachedClue by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || busy || engines?.any != true) return
        turns += LyricsLookup.Turn(true, text); input = ""; busy = true
        scope.launch {
            val c = cachedClue ?: clue().also { cachedClue = it }
            val req = LyricsLookup.chatRequest(turns.toList(), c, speech)
            val (hit, notes) = withContext(Dispatchers.IO) {
                LyricsRoute.search(UrlConnectionTransport(), engines!!.gemini, engines.groq, req, tavily = engines.tavily, readers = engines.readers, query = text) { t, src -> LyricsLookup.parseChat(t, src) }
            }
            val reply = hit?.value
            val memoryNote = if (hit?.via == LyricsRoute.Via.MEMORY) "(No web search worked, so this is from the AI's memory and may be wrong.) " else ""
            turns += reply?.text?.let { LyricsLookup.Turn(false, memoryNote + it) }
                ?: LyricsLookup.Turn(false, LyricsRoute.plainMiss(listenOffered = false), notes.joinToString("\n\n"))
            reply?.song?.let { offered = it.copy(via = hit?.via) }
            busy = false
            list.animateScrollToItem(turns.size)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A dialog has its own window: dark status bar icons on a light background, light ones on dark.
        val view = androidx.compose.ui.platform.LocalView.current
        val lightBg = MaterialTheme.colorScheme.background.luminance() > 0.5f
        androidx.compose.runtime.SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = lightBg
                    isAppearanceLightNavigationBars = lightBg
                }
            }
        }
        Surface(Modifier.fillMaxSize()) {
            // The input row sits at the bottom with the keyboard (imePadding), the messages scroll above it.
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (speech) "Ask about the speech" else "Ask about the song", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Text(
                    if (engines?.any != true) "Needs a free Gemini, Groq or Tavily key. Set it up in AI > Engines."
                    else "Tell Gemini what you know: some words, the title, the singer, the kind of song. It searches the web, and you can correct it (\"no, the older version\", \"only the second verse\"). What you type goes to Google.",
                    style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(turns.toList()) { t ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = if (t.user) Alignment.CenterEnd else Alignment.CenterStart) {
                            Surface(
                                color = if (t.user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(t.text)
                                    if (t.details.isNotEmpty()) {
                                        var open by remember { mutableStateOf(false) }
                                        TextButton(onClick = { open = !open }) { Text(if (open) "Hide details" else "Details") }
                                        if (open) Text(t.details, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                    if (busy) item { Text("Searching…", style = MaterialTheme.typography.bodySmall) }
                }
                offered?.let { f ->
                    Button(onClick = { onUse(f) }, Modifier.fillMaxWidth()) {
                        Text("Review lyrics: " + listOf(f.title, f.artist).filter { it.isNotEmpty() }.joinToString(" - ").ifEmpty { "found" })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it }, Modifier.weight(1f), label = { Text("Words, title or singer") }, maxLines = 3)
                    OutlinedButton(onClick = ::send, enabled = input.isNotBlank() && !busy && engines?.any == true) { Text("Send") }
                }
            }
        }
    }
}
