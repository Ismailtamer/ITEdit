package dev.itedit.feature.editor

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.itedit.core.ai.HandoffApp
import dev.itedit.core.media.GalleryAccess
import dev.itedit.core.media.GalleryItem
import dev.itedit.core.media.MediaStoreGallery
import dev.itedit.core.project.PickerTab
import dev.itedit.core.ai.JavaLinkHttp
import dev.itedit.core.ai.LinkMode
import dev.itedit.core.ai.LinkPlugins
import dev.itedit.core.ai.MediaProvider
import dev.itedit.core.ai.MediaProviders
import dev.itedit.core.ai.ResolvedFile
import dev.itedit.core.ytdlp.YtDlpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Download videos, audio and images from a pasted link (plugin space), add them to the project, and hand files to
 * other apps (Canva, Adobe Express...). Files are kept in files/downloads. Network runs only on Download.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkSheet(initialLink: String, onDismiss: () -> Unit, onLink: (String) -> Unit = {}, onFiles: (List<Uri>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AiSettingsStore(context) }
    var link by rememberSaveable { mutableStateOf(initialLink) }
    var mode by rememberSaveable { mutableStateOf(LinkMode.VIDEO) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var recent by remember { mutableStateOf(LinkFiles.recent(context)) }
    // Page links (YouTube, TikTok, ...) go through yt-dlp on this phone, or a Cobalt server the user set up.
    var engine by rememberSaveable { mutableStateOf("phone") }
    var ytdlpNote by remember { mutableStateOf<String?>(null) }
    var browsing by remember { mutableStateOf<MediaProvider?>(null) }
    var setup by remember { mutableStateOf(false) }
    val settings = remember { mutableStateOf(emptyMap<String, String>()) }
    val plugins = LinkPlugins.all.filter { it.fields.isNotEmpty() }
    val downloaders = remember { LinkFiles.installed(context, LinkPlugins.handoffDownloaders) }
    val editors = remember { LinkFiles.installed(context, LinkPlugins.editorApps) }

    // After the link is handed to Seal/Snaptube/..., look for the file they save and offer it, no Browse files needed.
    val gallery = remember { MediaStoreGallery(context) }
    val tab = if (mode == LinkMode.AUDIO) PickerTab.AUDIO else PickerTab.VIDEOS
    var handedOffAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var found by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    var handoffs by rememberSaveable { mutableStateOf(0) }
    var access by remember(tab) { mutableStateOf(gallery.access(tab)) }
    val askAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { access = gallery.access(tab) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(handoffs, tab, access) {
        val since = handedOffAt ?: return@LaunchedEffect
        if (access != GalleryAccess.FULL) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repeat(40) { // about two minutes: the other app may still be downloading
                found = gallery.loadSince(tab, since - 5)
                if (found.isEmpty()) kotlinx.coroutines.delay(3_000)
            }
        }
    }

    // Plugin settings (instance, key) are encrypted on the phone; loaded once.
    LaunchedEffect(Unit) {
        settings.value = withContext(Dispatchers.IO) {
            plugins.flatMap { p -> p.fields.map { f -> "${p.id}.${f.id}" to store.pluginSetting(p.id, f.id) } }.toMap()
        }
    }

    // One debounced writer, so quick typing can't finish out of order; the write itself can't be cancelled half way.
    LaunchedEffect(settings.value) {
        kotlinx.coroutines.delay(400)
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            plugins.forEach { p -> p.fields.forEach { f -> settings.value["${p.id}.${f.id}"]?.let { store.savePluginSetting(p.id, f.id, it) } } }
        }
    }

    fun download(from: String = link) {
        if (busy) return
        val text = LinkPlugins.extractLink(from) ?: from.trim()
        val onPhone = engine == "phone" && !LinkPlugins.direct.accepts(text)
        val plugin = LinkPlugins.pick(text, null)
        if (!onPhone && plugin?.id == "cobalt" && settings.value["cobalt.instance"].isNullOrBlank()) {
            setup = true
            error = "Cobalt needs a server address (Plugin settings below). Or switch to On this phone."
            return
        }
        if (!text.startsWith("http") || (!onPhone && plugin == null)) { error = "Paste a link that starts with https://"; return }
        busy = true; error = null; status = "Looking up the link..."; onLink(text)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (onPhone) return@withContext YtDlpEngine.fetch(context, text, mode, LinkFiles.dir(context)) { status = it }
                    plugin!!
                    val config = plugin.fields.associate { it.id to settings.value["${plugin.id}.${it.id}"].orEmpty() }
                    val files = plugin.resolve(text, mode, config, JavaLinkHttp)
                    files.mapIndexed { i, f ->
                        status = "Downloading ${i + 1} of ${files.size}..."
                        LinkFiles.fetch(context, f)
                    }
                }
            }
                .onSuccess { files -> recent = LinkFiles.recent(context); onFiles(files.map(Uri::fromFile)) }
                .onFailure { error = it.message?.takeIf { m -> m.isNotBlank() } ?: "Download failed. Check the link and connection." }
            busy = false; status = null
        }
    }

    browsing?.let { p ->
        ProviderBrowser(p, link.takeUnless { it.startsWith("http") }.orEmpty(), onClose = { browsing = null }) { url ->
            browsing = null
            link = url
            download(url)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Download from link", style = MaterialTheme.typography.titleMedium)
            Text(
                "Paste a link to a video, song or image. Only download what you own or have the right to use. " +
                    "File links and page links (YouTube, TikTok, Instagram...) download on this phone. A Cobalt server is optional.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(link, { link = it }, singleLine = true, placeholder = { Text("https://...") }, modifier = Modifier.weight(1f))
                TextButton(onClick = { link = LinkFiles.clipboardText(context) ?: link }) { Text("Paste") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinkMode.entries.forEach { m -> FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) }) }
            }
            Text("Search a site", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MediaProviders.all.forEach { p ->
                    FilterChip(selected = false, onClick = { browsing = p }, label = { Text(p.label) })
                }
            }
            if (!LinkPlugins.direct.accepts(link)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = engine == "phone", onClick = { engine = "phone" }, label = { Text("On this phone") })
                    FilterChip(selected = engine == "cobalt", onClick = { engine = "cobalt" }, label = { Text("Cobalt server") })
                }
            }
            if (busy) ProgressLine("Downloading…", null)
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { download() }, enabled = !busy && link.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Download and add") }

            TextButton(onClick = { setup = !setup }) { Text(if (setup) "Hide plugin settings" else "Plugin settings") }
            if (setup) {
                Text("On this phone (yt-dlp)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Downloads page links without a server or key. Sites change often, so it updates itself when a download fails. " +
                        "Private or login-only posts (some Instagram) can't be downloaded.",
                    style = MaterialTheme.typography.bodySmall,
                )
                ytdlpNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = {
                    ytdlpNote = "Updating..."
                    scope.launch {
                        ytdlpNote = runCatching { withContext(Dispatchers.IO) { YtDlpEngine.update(context) } }
                            .getOrElse { it.message ?: "Couldn't update. Check the connection." }
                    }
                }, enabled = !busy) { Text("Update downloader now") }
                plugins.forEach { p ->
                    Text(p.label, style = MaterialTheme.typography.titleSmall)
                    Text(p.about, style = MaterialTheme.typography.bodySmall)
                    p.fields.forEach { f ->
                        val k = "${p.id}.${f.id}"
                        OutlinedTextField(
                            settings.value[k].orEmpty(),
                            { v -> settings.value = settings.value + (k to v) },
                            label = { Text(f.label) }, placeholder = { Text(f.hint) }, singleLine = true,
                            visualTransformation = if (f.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Text(
                    "Cobalt is free and open source (cobalt.tools). Run your own server or use one you trust; ITEdit sends it only the link you paste.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (downloaders.isNotEmpty()) {
                Text("Or let another app download it", style = MaterialTheme.typography.titleSmall)
                Text("Opens the app with your link. When you come back, the new file shows here to add.", style = MaterialTheme.typography.bodySmall)
                if (handedOffAt != null) {
                    when {
                        access != GalleryAccess.FULL -> {
                            Text("Allow ITEdit to see your videos so it can find the file.", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { askAccess.launch(MediaStoreGallery.permissionsFor(tab)) }) { Text("Allow") }
                        }
                        found.isEmpty() -> Text("Waiting for the new file...", style = MaterialTheme.typography.bodySmall)
                        else -> found.forEach { g ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(g.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { onFiles(listOf(g.uri)) }) { Text("Add") }
                            }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    downloaders.forEach { a ->
                        TextButton(onClick = {
                            handedOffAt = System.currentTimeMillis() / 1000; handoffs++; found = emptyList(); access = gallery.access(tab)
                            LinkFiles.sendText(context, LinkPlugins.extractLink(link) ?: link.trim(), a)
                        }, enabled = link.isNotBlank()) { Text(a.label) }
                    }
                }
            }

            if (recent.isNotEmpty()) {
                Text("Downloaded", style = MaterialTheme.typography.titleSmall)
                recent.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { onFiles(listOf(Uri.fromFile(f))) }) { Text("Add") }
                        TextButton(onClick = { LinkFiles.sendFile(context, f, null) }) { Text("Send") }
                    }
                    if (editors.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            editors.forEach { a -> TextButton(onClick = { LinkFiles.sendFile(context, f, a) }) { Text("Edit in ${a.label}") } }
                        }
                    }
                }
                Text("Edited something in Canva or Adobe Express? Share it back to ITEdit from there and it is added to your project.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/**
 * Full-screen browser on a provider's search page. Sites can't be scraped for files (they change constantly and
 * most hide the video stream), so the user finds the clip, then taps "Download this page" to hand its address to
 * the downloader (Cobalt).
 */
@Composable
private fun ProviderBrowser(provider: MediaProvider, query: String, onClose: () -> Unit, onUse: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf(query) }
    var current by remember { mutableStateOf(provider.searchUrl(query)) }
    var web by remember { mutableStateOf<android.webkit.WebView?>(null) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            androidx.activity.compose.BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Close") }
                    OutlinedTextField(search, { search = it }, singleLine = true, placeholder = { Text("Search ${provider.label}") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = { web?.loadUrl(provider.searchUrl(search)) }) { Text("Go") }
                }
                androidx.compose.ui.viewinterop.AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        android.webkit.WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = object : android.webkit.WebViewClient() {
                                override fun doUpdateVisitedHistory(view: android.webkit.WebView, url: String, isReload: Boolean) { current = url }
                            }
                            loadUrl(current)
                            web = this
                        }
                    },
                    onRelease = { it.destroy(); web = null },
                )
                Button(onClick = { onUse(current) }, modifier = Modifier.fillMaxWidth().padding(8.dp)) { Text("Download this page") }
            }
        }
    }
}

/** Download folder, file download and hand-off intents for [LinkSheet]. */
internal object LinkFiles {
    fun dir(c: Context) = File(c.filesDir, "downloads").apply { mkdirs() }

    fun recent(c: Context): List<File> = dir(c).also { d -> d.listFiles { f -> f.name.endsWith(".part") && System.currentTimeMillis() - f.lastModified() > 3_600_000 }?.forEach { it.delete() } }.listFiles { f -> f.isFile && !f.name.endsWith(".part") }.orEmpty()
        .sortedByDescending { it.lastModified() }.take(15)

    /** Blocking download of [f] into files/downloads; a free name is chosen when one exists. */
    fun fetch(c: Context, f: ResolvedFile): File {
        var out = File(dir(c), f.fileName)
        var n = 1
        while (out.exists()) out = File(dir(c), f.fileName.substringBeforeLast('.') + "-${n++}." + f.fileName.substringAfterLast('.', "bin"))
        val part = File(out.path + ".part")
        val conn = URL(f.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "ITEdit (Android video editor)")
        try {
            if (conn.responseCode !in 200..299) error("The server answered ${conn.responseCode}. The link may need a login or has expired.")
            val type = conn.contentType.orEmpty().lowercase()
            if (type.startsWith("text/html")) error("That link is a web page, not a media file.")
            conn.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        if (part.length() == 0L) { part.delete(); error("The file was empty.") }
        if (!part.renameTo(out)) error("Couldn't save the file.")
        return out
    }

    fun clipboardText(c: Context): String? =
        c.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    fun installed(c: Context, apps: List<HandoffApp>) =
        apps.filter { runCatching { c.packageManager.getPackageInfo(it.packageName, 0) }.isSuccess }

    fun sendText(c: Context, text: String, app: HandoffApp) = launch(c, Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text).setPackage(app.packageName))

    /** Shares [f] with [app], or through the system chooser when [app] is null. */
    fun sendFile(c: Context, f: File, app: HandoffApp?) {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".share", f)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(c, if (app != null) send.setPackage(app.packageName) else Intent.createChooser(send, "Send to"))
    }

    private fun launch(c: Context, i: Intent) {
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { android.widget.Toast.makeText(c, "That app can't take this", android.widget.Toast.LENGTH_SHORT).show() }
    }
}
