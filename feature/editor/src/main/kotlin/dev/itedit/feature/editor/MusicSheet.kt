package dev.itedit.feature.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.LibraryTrack
import dev.itedit.core.ai.MusicLibrary
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Free music and sound effects (N-08). Searching needs the network; every track added is kept in
 * files/library, so "Downloaded" works offline and adding it again costs nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicSheet(vm: EditorViewModel, playheadUs: Long, initialQuery: String = "", onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var kind by rememberSaveable { mutableStateOf(MusicLibrary.Kind.MUSIC) }
    var results by remember { mutableStateOf(MusicCache.list(context)) }
    var showingCache by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    val store = remember { AiSettingsStore(context) }
    var source by rememberSaveable { mutableStateOf(MusicLibrary.Source.OPENVERSE) }
    var catalogLink by remember { mutableStateOf<String?>(null) } // a catalog added from GitHub, when chosen
    val catalogs by store.musicCatalogs.collectAsState(emptyList())
    var catalogTracks by remember { mutableStateOf<List<LibraryTrack>>(emptyList()) }
    var keyInput by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(true) }
    var newLink by remember { mutableStateOf("") }
    val player = remember { MediaPlayer() }
    DisposableEffect(Unit) { onDispose { player.release() } }

    fun search() {
        if (query.isBlank() && catalogLink == null) return
        busy = true
        error = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (catalogLink != null) MusicLibrary.filterCatalog(catalogTracks, query)
                    else MusicLibrary.search(query, kind, 1, source, if (source.keyPage != null) store.musicKey(source.name) else "")
                }
            }
                .onSuccess { results = it; showingCache = false; if (it.isEmpty()) error = "Nothing found. Try other words." }
                .onFailure { error = it.message ?: "Couldn't reach the music library. Check the connection." }
            busy = false
        }
    }

    fun pickSource(s: MusicLibrary.Source) {
        source = s
        catalogLink = null
        error = null
        results = emptyList()
        scope.launch { hasKey = s.keyPage == null || store.musicKey(s.name).isNotBlank() }
    }

    LaunchedEffect(source) { hasKey = source.keyPage == null || store.musicKey(source.name).isNotBlank() }
    LaunchedEffect(Unit) { if (initialQuery.isNotBlank()) search() } // arrives from Scenes & match with the mood's search words

    fun openCatalog(link: String) {
        busy = true
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { MusicLibrary.loadCatalog(link) ?: error("That isn't a GitHub repo link") } }
                .onSuccess { (url, tracks) -> catalogLink = url; catalogTracks = tracks; results = tracks; showingCache = false; hasKey = true
                    if (tracks.isEmpty()) error = "No usable tracks. The repo needs itedit-music.json (cc0, pdm, by or by-sa tracks)." }
                .onFailure { error = "Couldn't load it: ${it.message ?: "no connection"}" }
            busy = false
        }
    }

    fun preview(t: LibraryTrack) {
        player.reset()
        if (playing == t.id) { playing = null; return }
        val cached = MusicCache.file(context, t).takeIf { it.isFile }
        runCatching {
            player.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            if (cached != null) player.setDataSource(cached.absolutePath) else player.setDataSource(t.url)
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener { playing = null }
            player.prepareAsync()
            playing = t.id
        }.onFailure { error = "Couldn't play the preview" }
    }

    fun add(t: LibraryTrack) {
        busy = true
        error = null
        player.reset()
        playing = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { MusicCache.fetch(context, t) } }
                .onSuccess { ref ->
                    vm.addVoiceover(ref, playheadUs)
                    if (t.needsCredit) {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Music credit", t.attribution.ifEmpty { "${t.title} by ${t.creator} (${t.licenseLabel})" }))
                        vm.say("Added. Its credit line is copied: paste it in your video description.")
                    }
                    onDismiss()
                }
                .onFailure { error = "Download failed: ${it.message ?: "no connection"}" }
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Music & sound effects", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicLibrary.Kind.entries.forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k; search() }, label = { Text(k.label) })
                }
                FilterChip(selected = showingCache, onClick = { results = MusicCache.list(context); showingCache = true }, label = { Text("Downloaded") })
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicLibrary.Source.entries.forEach { s ->
                    FilterChip(selected = catalogLink == null && source == s, onClick = { pickSource(s) }, label = { Text(s.label) })
                }
                catalogs.forEach { link ->
                    FilterChip(selected = catalogLink == link, onClick = { openCatalog(link) }, label = { Text(link.removePrefix("https://github.com/")) },
                        trailingIcon = { Text("✕", Modifier.clickable { scope.launch { store.setMusicCatalogs(catalogs - link) }; if (catalogLink == link) pickSource(source) }) })
                }
            }
            if (hasKey && source.keyPage != null && catalogLink == null) {
                TextButton(onClick = { hasKey = false }) { Text("Change key") }
            }
            if (!hasKey && source.keyPage != null && catalogLink == null) {
                Text("${source.label} needs your own free key (no cost). Get it at ${source.keyPage}, then paste it here. It stays on this phone.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(keyInput, { keyInput = it }, singleLine = true, placeholder = { Text("Key") }, modifier = Modifier.weight(1f))
                    Button(onClick = { scope.launch { store.saveMusicKey(source.name, keyInput); keyInput = ""; hasKey = true } }, enabled = keyInput.isNotBlank()) { Text("Save") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(newLink, { newLink = it }, singleLine = true, placeholder = { Text("Add a source: GitHub repo link") }, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val l = newLink.trim()
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { MusicLibrary.loadCatalog(l) ?: error("That isn't a GitHub repo link") } }
                            .onSuccess { (url, _) -> store.setMusicCatalogs((catalogs + url).distinct()); newLink = ""; openCatalog(url) }
                            .onFailure { error = "Couldn't add it: ${it.message ?: "no connection"}. The repo needs itedit-music.json." }
                    }
                }, enabled = newLink.isNotBlank() && !busy) { Text("Add") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(if (kind == MusicLibrary.Kind.MUSIC) "Mood or genre: happy, lofi, epic…" else "Sound: whoosh, applause, click…") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth(),
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (showingCache && results.isEmpty()) {
                Text("Search above. Free tracks that allow use in monetised videos, from Openverse, Jamendo and Freesound, or a GitHub catalog you add. Every result shows its licence.", style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(results, key = { it.id }) { t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { preview(t) }) { Text(if (playing == t.id) "■" else "▶") }
                        Column(Modifier.weight(1f)) {
                            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val len = if (t.durationMs > 0) "%d:%02d · ".format(t.durationMs / 60_000, t.durationMs / 1000 % 60) else ""
                            Text("$len${t.creator.ifEmpty { "Unknown" }} · ${t.licenseLabel}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(onClick = { add(t) }, enabled = !busy) { Text("Add") }
                    }
                }
            }
        }
    }
}

/** files/library: downloaded tracks plus a JSON sidecar each, so they can be listed and credited offline. */
internal object MusicCache {
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(context: Context) = File(context.filesDir, "library").apply { mkdirs() }

    fun file(context: Context, t: LibraryTrack) = File(dir(context), MusicLibrary.fileName(t))

    fun list(context: Context): List<LibraryTrack> =
        dir(context).listFiles { f -> f.extension == "json" }.orEmpty().sortedByDescending { it.lastModified() }
            .mapNotNull { f -> runCatching { json.decodeFromString(LibraryTrack.serializer(), f.readText()) }.getOrNull() }
            .filter { file(context, it).isFile }

    /** The cached file for [t], downloading it first if needed; a [MediaRef] ready to place. Blocking. */
    fun fetch(context: Context, t: LibraryTrack): MediaRef {
        val out = file(context, t)
        if (!out.isFile || out.length() == 0L) {
            val part = File(out.path + ".part")
            val conn = URL(t.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "ITEdit (Android video editor)")
            try {
                if (conn.responseCode !in 200..299) error("server answered ${conn.responseCode}")
                conn.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            } finally {
                conn.disconnect()
            }
            if (!part.renameTo(out)) error("couldn't save the file")
            File(out.path.substringBeforeLast('.') + ".json").writeText(json.encodeToString(LibraryTrack.serializer(), t))
        }
        val durationUs = runCatching {
            MediaMetadataRetriever().run {
                try {
                    setDataSource(out.absolutePath)
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()?.times(1_000)
                } finally {
                    release()
                }
            }
        }.getOrNull() ?: (t.durationMs * 1_000)
        if (durationUs <= 0) error("the file isn't playable audio")
        return MediaRef(
            id = UUID.randomUUID().toString(),
            kind = MediaKind.AUDIO,
            displayName = t.title,
            originalUri = Uri.fromFile(out).toString(),
            sizeBytes = out.length(),
            durationUs = durationUs,
        )
    }
}
