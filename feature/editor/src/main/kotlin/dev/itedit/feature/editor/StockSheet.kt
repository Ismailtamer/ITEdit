package dev.itedit.feature.editor

import android.content.Context
import android.graphics.BitmapFactory
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.StockClips
import dev.itedit.core.ai.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free stock clips (Pexels and Pixabay, the user's own free key) for B-roll. Opens empty from the tool rail, or with the
 * words and spot of a B-roll mark from Scenes & match ([atUs], [maxUs]). Arabic words are translated first through the AI
 * router, because neither service searches Arabic. A clip lands full-frame and muted on an overlay lane.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StockSheet(vm: EditorViewModel, playheadUs: Long, initialQuery: String = "", atUs: Long? = null, maxUs: Long = 0, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val store = remember { AiSettingsStore(context) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var provider by rememberSaveable { mutableStateOf(StockClips.Provider.PEXELS) }
    var shape by rememberSaveable { mutableStateOf(StockClips.Shape.ANY) }
    var results by remember { mutableStateOf<List<StockClips.Clip>>(emptyList()) }
    var searched by remember { mutableStateOf<String?>(null) } // the English words actually used
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var hasKey by remember { mutableStateOf(true) }
    var keyInput by remember { mutableStateOf("") }
    var previewing by remember { mutableStateOf<StockClips.Clip?>(null) }

    LaunchedEffect(provider) { hasKey = store.musicKey(provider.name).isNotBlank() }

    fun search() {
        if (query.isBlank() || busy) return
        busy = true
        error = null
        previewing = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val words = if (StockClips.needsTranslation(query)) translate(store, query) else query.trim()
                    searched = words.takeIf { it != query.trim() }
                    StockApi.search(context, provider, words, store.musicKey(provider.name), shape)
                }
            }
                .onSuccess { results = it; if (it.isEmpty()) error = "Nothing found. Try other words." }
                .onFailure { error = it.message ?: "Couldn't reach ${provider.label}. Check the connection." }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (initialQuery.isNotBlank() && hasKey) search() }

    fun add(c: StockClips.Clip) {
        busy = true
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { StockApi.download(context, c) } }
                .onSuccess { file -> vm.addStockClip(file, atUs ?: playheadUs, maxUs); onDismiss() }
                .onFailure { error = "Download failed: ${it.message ?: "no connection"}" }
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Free stock clips", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StockClips.Provider.entries.forEach { p -> FilterChip(selected = provider == p, onClick = { provider = p; results = emptyList(); error = null }, label = { Text(p.label) }) }
                StockClips.Shape.entries.forEach { s -> FilterChip(selected = shape == s, onClick = { shape = s }, label = { Text(s.label) }) }
            }
            if (!hasKey) {
                Text("${provider.label} gives free clips with your own free key. It costs nothing and stays on this phone.", style = MaterialTheme.typography.bodySmall)
                Text(provider.steps, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { uri.openUri(provider.keyPage) }) { Text("Open ${provider.label} to get the key") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(keyInput, { keyInput = it }, singleLine = true, placeholder = { Text("Key") }, modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch { store.saveMusicKey(provider.name, keyInput); keyInput = ""; hasKey = true; search() } }, enabled = keyInput.isNotBlank()) { Text("Save") }
                }
            } else {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("What to show: sea waves, city night… (Arabic works too)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = { TextButton(onClick = { search() }, enabled = query.isNotBlank() && !busy) { Text("Search") } },
                )
                searched?.let { Text("Searched for: $it", style = MaterialTheme.typography.bodySmall) }
            }
            if (busy) ProgressLine("Working…", null)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            previewing?.let { c ->
                AndroidView(
                    factory = { ctx -> VideoView(ctx).apply { setOnPreparedListener { it.isLooping = true; it.setVolume(0f, 0f); start() } } },
                    update = { v -> if (v.tag != c.previewUrl) { v.tag = c.previewUrl; v.setVideoPath(c.previewUrl) } },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(results, key = { it.provider.name + it.id }) { c ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Thumb(c.thumbUrl)
                        Column(Modifier.weight(1f)) {
                            Text(c.credit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("%d:%02d · %dp".format(c.durationMs / 60_000, c.durationMs / 1000 % 60, minOf(c.width, c.height)), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { previewing = if (previewing?.id == c.id) null else c }) { Text(if (previewing?.id == c.id) "■" else "▶") }
                        Button(onClick = { add(c) }, enabled = !busy) { Text("Add") }
                    }
                }
            }
            TextButton(onClick = { uri.openUri(provider.site) }) { Text("Videos provided by ${provider.label}") }
        }
    }
}

@Composable
private fun Thumb(url: String) {
    val bmp by produceState<android.graphics.Bitmap?>(null, url) {
        value = withContext(Dispatchers.IO) { runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull() }
    }
    bmp?.let { Image(it.asImageBitmap(), null, Modifier.size(72.dp, 48.dp), contentScale = ContentScale.Crop) } ?: androidx.compose.foundation.layout.Spacer(Modifier.size(72.dp, 48.dp))
}

/** Arabic (or other) words to English search words through whichever AI provider is on; blocking. */
private suspend fun translate(store: AiSettingsStore, query: String): String {
    val configs = store.configs().filter { it.provider != dev.itedit.core.ai.AiProvider.CLIPBOARD }
    val reply = AiRouter(UrlConnectionTransport(30_000)).complete(configs, StockClips.translationRequest(query), order = AiRouter.BEST_FOR_ARABIC)
    return when (reply) {
        is AiResult.Ok -> StockClips.cleanTranslation(reply.text) ?: error("Couldn't turn those words into English. Type English words instead.")
        else -> error("Searching in Arabic needs an AI provider (AI settings, free Gemini works). Or type English words.")
    }
}

/** Search (responses kept 24 hours, as Pixabay requires) and download (files kept in files/stock for offline reuse). */
internal object StockApi {
    private const val DAY_MS = 24L * 3600 * 1000

    private fun open(url: String, headers: Map<String, String>) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "ITEdit (Android video editor)")
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }

    fun search(context: Context, p: StockClips.Provider, query: String, key: String, shape: StockClips.Shape): List<StockClips.Clip> {
        val dir = File(context.cacheDir, "stock").apply { mkdirs() }
        val cached = File(dir, StockClips.cacheKey(p, query, shape, 1).hashCode().toUInt().toString(16) + ".json")
        val body = if (cached.isFile && System.currentTimeMillis() - cached.lastModified() < DAY_MS) cached.readText() else {
            val conn = open(StockClips.searchUrl(p, query, key, shape), if (p == StockClips.Provider.PEXELS) mapOf("Authorization" to key.trim()) else emptyMap())
            try {
                when (val code = conn.responseCode) {
                    in 200..299 -> conn.inputStream.bufferedReader().use { it.readText() }.also { cached.writeText(it) }
                    401, 403 -> error("${p.label} refused the key. Check it in Settings > Add-ons and connectors.")
                    429 -> error("${p.label}'s free limit is reached for now. Try again later.")
                    else -> error("${p.label} answered $code")
                }
            } finally {
                conn.disconnect()
            }
        }
        val all = if (p == StockClips.Provider.PEXELS) StockClips.parsePexels(body) else StockClips.parsePixabay(body)
        return all.filter { StockClips.matches(it, shape) }
    }

    fun download(context: Context, c: StockClips.Clip): File {
        val out = File(File(context.filesDir, "stock").apply { mkdirs() }, c.fileName)
        if (out.isFile && out.length() > 0) return out
        val part = File(out.path + ".part")
        val conn = open(c.fileUrl, emptyMap()).apply { instanceFollowRedirects = true }
        try {
            if (conn.responseCode !in 200..299) error("server answered ${conn.responseCode}")
            conn.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
        } finally {
            conn.disconnect()
        }
        if (!part.renameTo(out)) error("couldn't save the file")
        return out
    }
}
