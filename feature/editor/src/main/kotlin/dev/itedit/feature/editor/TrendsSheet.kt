package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AiRequest
import dev.itedit.core.ai.LyricsRoute
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.TrendStyle
import dev.itedit.core.project.Trends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

private val PLATFORMS = listOf("TikTok", "Instagram Reels", "YouTube Shorts", "Snapchat", "Facebook Reels", "X")

/**
 * "Update trends": asks the AI what is trending on social platforms and reads GitHub repos that publish styles, then
 * lists what it found by language (Arabic about half) for the user to tick and adopt. Adopted looks land in the
 * caption style library under Trending. Nothing from the internet is run: looks are only names and numbers.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TrendsSheet(settings: AiSettingsStore, onAdopted: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { TrendStore(context) }
    val router = remember { AiRouter(UrlConnectionTransport(25_000)) }
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<TrendStyle>>(emptyList()) }
    var tools by remember { mutableStateOf<List<TrendFinder.Repo>>(emptyList()) }
    var paste by remember { mutableStateOf<String?>(null) }
    var reply by remember { mutableStateOf("") }
    var liveSearch by remember { mutableStateOf(true) }
    var liveSources by remember { mutableStateOf<List<String>>(emptyList()) }
    val picked = remember { mutableStateListOf<String>() }

    fun show(styles: List<TrendStyle>, note: String) {
        found = Trends.balance(styles.distinctBy { it.id })
        picked.clear()
        message = if (found.isEmpty()) note else null
    }

    fun update() {
        busy = true; message = null; paste = null; liveSources = emptyList(); step = "Starting"
        job = scope.launch {
            val all = mutableListOf<TrendStyle>()
            val notes = mutableListOf<String>()
            try {
                // Every step has its own time limit, so a slow server ends the search with a message instead of hanging it.
                step = "GitHub repos"
                val gh = withTimeoutOrNull(25_000) { runCatching { TrendFinder.github() } }
                if (gh == null) notes += "GitHub took too long, skipped"
                else gh.onSuccess { all += it.styles; tools = it.tools }.onFailure { notes += "GitHub: ${it.message}" }
                val configs = withContext(Dispatchers.IO) { settings.configs() }
                val gemini = configs.firstOrNull { it.provider == AiProvider.GEMINI && it.enabled && it.apiKey.isNotBlank() }
                val groq = configs.firstOrNull { it.provider == AiProvider.GROQ && it.enabled && it.apiKey.isNotBlank() }
                if (liveSearch && (gemini != null || groq != null)) {
                    val (ls, lp) = Trends.prompt(24, PLATFORMS, live = true)
                    // Gemini search (free on 2.5 models), then Groq browser search; no memory step here (the router below does that, labelled).
                    val res = withTimeoutOrNull(50_000) {
                        withContext(Dispatchers.IO) {
                            LyricsRoute.search(UrlConnectionTransport(25_000), gemini, groq, AiRequest(ls, lp), memory = false, budgetMs = 40_000, onStep = { step = it }) { text, srcs -> Trends.parse(text).takeIf { it.isNotEmpty() }?.let { it to srcs } }
                        }
                    }
                    val hit = res?.first
                    if (res == null) notes += "Live web search took too long (over 50 s), stopped; using the AI's memory"
                    else if (hit == null) notes += "Live search gave no styles (${res.second.joinToString(" ")}); using the AI's memory"
                    else {
                        val (styles, srcs) = hit.value
                        // Gemini must cite pages to count as live; Groq's search runs server-side and cites none to us.
                        if (hit.via == LyricsRoute.Via.GEMINI_SEARCH && srcs.isEmpty()) { all += styles; notes += "Live search didn't cite any pages, so those results are marked as memory" }
                        else { all += Trends.markLive(styles); liveSources = if (hit.via == LyricsRoute.Via.GROQ_SEARCH) listOf("Groq web search") else srcs.take(8) }
                    }
                }
                val (system, prompt) = Trends.prompt(24, PLATFORMS)
                if (all.none { it.live }) {
                    step = "AI engine (memory)"
                    val r = withTimeoutOrNull(40_000) { withContext(Dispatchers.IO) { router.complete(configs, AiRequest(system, prompt)) } }
                    when (r) {
                        null -> notes += "The AI engine took too long (over 40 s), stopped"
                        is AiResult.Ok -> all += Trends.parse(r.text).ifEmpty { notes += "The AI reply had no styles"; emptyList() }
                        is AiResult.Clipboard -> paste = "$system\n\n$prompt"
                        is AiResult.Failed -> notes += r.message
                    }
                }
                show(all, notes.joinToString(". ").ifEmpty { "Nothing new found" })
            } catch (e: kotlinx.coroutines.CancellationException) {
                show(all, "Cancelled")
                throw e
            } catch (e: Throwable) {
                show(all, "Search failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Trending styles", style = MaterialTheme.typography.titleLarge)
            Text(
                "Searches the web with Gemini (if you turn it on), or asks your AI engine, what is trending on ${PLATFORMS.joinToString(", ")} and reads GitHub repos that publish styles (topic itedit-styles). " +
                    "TikTok, Instagram and the others have no search an app can use, so results are labelled Live search (a real web search, cited pages) or AI memory (may be months behind). " +
                    "Looks are only settings (colours, word effects); no code from the internet is run.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth().clickable { liveSearch = !liveSearch }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(liveSearch, { liveSearch = it })
                Text("Live web search with your Gemini key (free: Gemini 2.5 Flash-Lite, up to 500 a day). Off = the AI's memory only.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = ::update, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (found.isEmpty()) "Update" else "Update again") }
            if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp); Text("Searching: $step…", Modifier.weight(1f))
                OutlinedButton(onClick = { job?.cancel() }) { Text("Cancel") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            paste?.let { prompt ->
                Text("Your engine is the Claude app: copy the request, paste the answer from Claude here.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ITEdit", prompt))
                }) { Text("Copy request") }
                OutlinedTextField(reply, { reply = it }, Modifier.fillMaxWidth(), label = { Text("Claude's answer") }, maxLines = 6)
                Button(onClick = { show(found + Trends.parse(reply), "No styles in that answer"); paste = null }, enabled = reply.isNotBlank()) { Text("Use answer") }
            }
            if (found.isNotEmpty()) {
                if (liveSources.isNotEmpty()) Text("Live search read: ${liveSources.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val byLang = found.groupBy { it.lang }.toList().sortedWith(compareBy({ it.first != "ar" }, { -it.second.size }))
                byLang.forEach { (lang, list) ->
                    Text("${Trends.languageName(lang)} (${list.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    list.forEach { t ->
                        Row(Modifier.fillMaxWidth().clickable { if (t.id in picked) picked.remove(t.id) else picked.add(t.id) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(t.id in picked, { if (it) picked.add(t.id) else picked.remove(t.id) })
                            Column(Modifier.weight(1f)) {
                                Text(t.name, style = MaterialTheme.typography.bodyMedium)
                                Text(listOf(if (t.live) "Live search" else if (t.source.startsWith("GitHub")) "GitHub" else "AI memory", t.source, t.why).distinct().filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picked.clear(); picked.addAll(found.map { it.id }) }) { Text("Select all") }
                    Button(onClick = {
                        val chosen = found.filter { it.id in picked }
                        scope.launch { withContext(Dispatchers.IO) { store.add(chosen) }; onAdopted(); onDismiss() }
                    }, enabled = picked.isNotEmpty()) { Text("Adopt ${picked.size}") }
                }
                Text("Adopted looks appear under Trending in the style picker.", style = MaterialTheme.typography.bodySmall)
            }
            if (tools.isNotEmpty()) {
                Text("GitHub tools and plugins to look at", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                Text("These can't be imported (they are code, not styles). Ask the author to add an itedit-styles.json.", style = MaterialTheme.typography.bodySmall)
                tools.forEach { r ->
                    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text("${r.fullName}  ★${r.stars}", style = MaterialTheme.typography.bodyMedium)
                            if (r.description.isNotBlank()) Text(r.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
