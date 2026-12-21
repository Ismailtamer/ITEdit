package dev.itedit.core.storage

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.LruCache
import dev.itedit.core.project.FontEntry
import dev.itedit.core.project.FontIndex
import dev.itedit.core.project.font.FontFiles
import dev.itedit.core.project.font.FontFormatException
import dev.itedit.core.project.font.FontLibraryIndex
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.FontSource
import dev.itedit.core.project.font.GoogleFamily
import dev.itedit.core.project.font.GoogleFonts
import dev.itedit.core.project.font.LibraryFont
import dev.itedit.core.project.font.OpenFont
import dev.itedit.core.project.font.WebFont
import dev.itedit.core.project.font.WebFontScan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Outcome of adding fonts, for the "saved" confirmation. */
data class FontAddResult(val saved: List<FontEntry>, val failed: List<String>)

/**
 * Every font ITEdit can use:
 * - the library in app storage (`files/fonts/`): fonts imported from the phone and fonts downloaded from Google Fonts,
 *   converted to plain .ttf/.otf on the way in (WOFF, WOFF2 and TTC/OTC collections included);
 * - an optional linked "ITEdit Assets" folder (its `fonts/` subfolder), read in place through SAF.
 */
class FontLibrary(context: Context) {

    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("assets", Context.MODE_PRIVATE)
    private val typefaces = LruCache<String, Typeface>(TYPEFACE_CACHE_SIZE)
    /** Scripts of assets-folder fonts, learned when each is first loaded (keys map to null when unknown). */
    private val scripts: MutableMap<String, FontScript?> = java.util.Collections.synchronizedMap(HashMap())
    private val dir = File(this.context.filesDir, "fonts").apply { mkdirs() }
    private val indexFile = File(dir, "library.json")
    private val writeLock = Mutex()

    @Volatile private var library: List<LibraryFont> = emptyList()
    @Volatile private var folder: List<FontEntry> = emptyList()

    private val _fonts = MutableStateFlow<List<FontEntry>>(emptyList())
    /** Library fonts first (newest import/download sources together), then assets-folder fonts. */
    val fonts: StateFlow<List<FontEntry>> = _fonts.asStateFlow()

    private val _catalog = MutableStateFlow<List<GoogleFamily>>(emptyList())
    val catalog: StateFlow<List<GoogleFamily>> = _catalog.asStateFlow()

    private val _favourites = MutableStateFlow(prefs.getStringSet(KEY_FAVOURITES, emptySet()).orEmpty().toSet())
    /** Keys of starred fonts, for the Favourites tab. */
    val favourites: StateFlow<Set<String>> = _favourites.asStateFlow()

    fun toggleFavourite(key: String) {
        val next = _favourites.value.let { if (key in it) it - key else it + key }
        prefs.edit().putStringSet(KEY_FAVOURITES, next).apply()
        _favourites.value = next
    }

    val assetsFolder: Uri? get() = prefs.getString(KEY_TREE, null)?.let(Uri::parse)

    fun setAssetsFolder(tree: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.edit().putString(KEY_TREE, tree.toString()).apply()
    }

    /** Reloads the library index and re-lists the assets folder. */
    suspend fun refresh(): List<FontEntry> = withContext(Dispatchers.IO) {
        val listed = listFolder()
        writeLock.withLock {
            library = if (indexFile.exists()) FontLibraryIndex.decode(indexFile.readText()).filter { File(dir, it.file).exists() } else emptyList()
            folder = listed
            publish()
        }
    }

    private fun publish(): List<FontEntry> {
        val entries = library.map { f ->
            FontEntry(keyOf(f.file), f.file, f.family, f.style, f.source, f.script)
        } + folder.map { it.copy(script = scripts[it.key] ?: it.script) }
        _fonts.value = entries
        return entries
    }

    /**
     * Copies font files picked on the phone into the library. Any supported format, and `.zip` packs (with nested folders
     * or zips inside); bad files are reported, not fatal.
     */
    suspend fun importFiles(uris: List<Uri>): FontAddResult = withContext(Dispatchers.IO) {
        val saved = ArrayList<FontEntry>()
        val failed = ArrayList<String>()
        for (uri in uris) {
            val name = displayName(uri)
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException("could not open the file")
                input.use {
                    if (name.endsWith(".zip", ignoreCase = true)) {
                        importZip(it, name, 0, saved, failed)
                    } else {
                        val bytes = it.readCapped(MAX_FONT_BYTES)
                        if (isZip(bytes)) importZip(bytes.inputStream(), name, 0, saved, failed)
                        else saved += save(bytes, FontSource.IMPORTED, familyOverride = null, scriptOverride = null)
                    }
                }
            } catch (e: Exception) {
                failed += "$name: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        FontAddResult(saved, failed)
    }

    /** Imports every font in a picked folder, walking subfolders and unpacking any `.zip` found. */
    suspend fun importTree(tree: Uri): FontAddResult = withContext(Dispatchers.IO) {
        val files = ArrayList<Uri>()
        fun walk(parentId: String, depth: Int) {
            for (child in children(tree, parentId)) {
                if (files.size >= MAX_FOLDER_FILES) return
                if (child.name.startsWith(".") || child.name == "__MACOSX") continue
                if (child.isDir) {
                    if (depth < MAX_SCAN_DEPTH) walk(child.id, depth + 1)
                } else {
                    val lower = child.name.lowercase()
                    if (lower.endsWith(".zip") || FONT_EXTS.any { lower.endsWith(it) }) {
                        files += DocumentsContract.buildDocumentUriUsingTree(tree, child.id)
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), 0)
        if (files.isEmpty()) FontAddResult(emptyList(), listOf("no font files or .zip packs found in that folder"))
        else importFiles(files)
    }

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() && b[2] == 0x03.toByte() && b[3] == 0x04.toByte()

    /** Saves every font inside a zip stream, including fonts in subfolders and in zips nested up to 2 levels deep. */
    private suspend fun importZip(input: java.io.InputStream, label: String, depth: Int, saved: MutableList<FontEntry>, failed: MutableList<String>) {
        var seen = 0
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null && seen < MAX_ZIP_ENTRIES) {
                seen++
                val name = entry.name
                val leaf = name.substringAfterLast('/')
                val lower = leaf.lowercase()
                if (!entry.isDirectory && !name.startsWith("__MACOSX/") && !leaf.startsWith(".")) {
                    val isFont = FONT_EXTS.any { lower.endsWith(it) }
                    if (isFont || (lower.endsWith(".zip") && depth < 2)) {
                        try {
                            val bytes = zis.readCapped(MAX_FONT_BYTES)
                            if (isFont) saved += save(bytes, FontSource.IMPORTED, familyOverride = null, scriptOverride = null)
                            else importZip(bytes.inputStream(), "$label/$leaf", depth + 1, saved, failed)
                        } catch (e: Exception) {
                            failed += "$label/$name: ${e.message ?: e.javaClass.simpleName}"
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    /** Downloads the regular face of a Google Fonts family into the library. Needs network; the user starts it. */
    suspend fun downloadGoogle(family: GoogleFamily): FontAddResult = withContext(Dispatchers.IO) {
        try {
            val css = httpText(GoogleFonts.cssUrl(family))
            val url = GoogleFonts.fontUrl(css) ?: throw IOException("Google Fonts sent no file")
            FontAddResult(save(httpBytes(url), FontSource.GOOGLE, familyOverride = family.family, scriptOverride = family.script), emptyList())
        } catch (e: Exception) {
            FontAddResult(emptyList(), listOf("${family.family}: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    /** Downloads a free Arabic font (direct GitHub file) into the library. Needs network; the user starts it. */
    suspend fun downloadOpen(font: OpenFont): FontAddResult = withContext(Dispatchers.IO) {
        try {
            FontAddResult(save(openBytes(font), FontSource.OPEN_ARABIC, familyOverride = font.family, scriptOverride = font.script), emptyList())
        } catch (e: Exception) {
            FontAddResult(emptyList(), listOf("${font.family}: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    /**
     * Fetches a web page the user pasted and lists the font files it offers: `@font-face` rules (also in up to 8 linked
     * stylesheets) and direct links to font files or .zip packs. Pages that need a login or build their content with
     * JavaScript show nothing. Needs network; the user starts it.
     */
    suspend fun scanSite(pageUrl: String): List<WebFont> = withContext(Dispatchers.IO) {
        val url = if (pageUrl.contains("://")) pageUrl.trim() else "https://" + pageUrl.trim()
        val html = httpText(url)
        val css = WebFontScan.stylesheets(html, url).take(MAX_SITE_STYLESHEETS).mapNotNull { runCatching { httpText(it) to it }.getOrNull() }
        (WebFontScan.fonts(html, url) + css.flatMap { (text, base) -> WebFontScan.fonts(text, base) }).distinctBy { it.url }
    }

    /** Saves a font (or every font inside a .zip) found by [scanSite] into the library. */
    suspend fun downloadWeb(font: WebFont): FontAddResult = withContext(Dispatchers.IO) {
        val saved = ArrayList<FontEntry>()
        val failed = ArrayList<String>()
        try {
            val bytes = webBytes(font.url)
            if (font.isZip || isZip(bytes)) importZip(bytes.inputStream(), font.family, 0, saved, failed)
            else saved += save(bytes, FontSource.WEB, familyOverride = null, scriptOverride = null)
        } catch (e: Exception) {
            failed += "${font.family}: ${e.message ?: e.javaClass.simpleName}"
        }
        FontAddResult(saved, failed)
    }

    /** A preview typeface for a website font (cached, converted from WOFF/WOFF2 when needed). Null for zips or unreadable files. */
    suspend fun previewWeb(font: WebFont): Typeface? {
        if (font.isZip) return null
        val key = "web:${font.url}"
        typefaces.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val file = File(File(context.cacheDir, "font-previews").apply { mkdirs() }, "w-" + sha1(font.url) + ".ttf")
                if (!file.exists()) {
                    val face = FontFiles.faces(webBytes(font.url)).first()
                    val tmp = File.createTempFile("web", ".tmp", file.parentFile)
                    tmp.writeBytes(face)
                    tmp.renameTo(file)
                }
                Typeface.Builder(file).build()
            }.getOrNull()?.also { typefaces.put(key, it) }
        }
    }

    private fun webBytes(url: String): ByteArray {
        val file = File(File(context.cacheDir, "font-previews").apply { mkdirs() }, "wr-" + sha1(url))
        if (file.exists()) return file.readBytes()
        return httpBytes(url).also { bytes ->
            val tmp = File.createTempFile("webraw", ".tmp", file.parentFile)
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
    }

    /** The font file for previews, cached so "Get" does not download it twice. */
    private fun openBytes(font: OpenFont): ByteArray {
        val file = File(File(context.cacheDir, "font-previews").apply { mkdirs() }, "o-" + sha1(font.url) + ".ttf")
        if (file.exists()) return file.readBytes()
        return httpBytes(font.url).also { bytes ->
            val tmp = File.createTempFile("open", ".tmp", file.parentFile)
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
    }

    suspend fun previewOpen(font: OpenFont): Typeface? {
        val key = "of:${font.family}"
        typefaces.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                openBytes(font)
                Typeface.Builder(File(File(context.cacheDir, "font-previews"), "o-" + sha1(font.url) + ".ttf")).build()
            }.getOrNull()?.also { typefaces.put(key, it) }
        }
    }

    /** Removes a library font (assets-folder fonts are the user's files and are never deleted). */
    suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val file = library.firstOrNull { keyOf(it.file) == key } ?: return@withLock
            library = library - file
            writeIndex()
            File(dir, file.file).delete()
            typefaces.remove(key)
            publish()
        }
    }

    private suspend fun save(bytes: ByteArray, source: FontSource, familyOverride: String?, scriptOverride: FontScript?): List<FontEntry> {
        val faces = FontFiles.faces(bytes) // throws FontFormatException with a readable reason
        return writeLock.withLock {
            val added = ArrayList<LibraryFont>()
            val written = ArrayList<File>()
            val taken = library.map { it.file }.toMutableSet()
            try {
                for (face in faces) {
                    val info = FontFiles.info(face)
                    val family = familyOverride ?: info.family
                    // The same family and style again keeps its file name, so projects that use it keep working.
                    val existing = library.firstOrNull { it.family.equals(family, true) && it.style.equals(info.style, true) }
                    val fileName = existing?.file ?: FontLibraryIndex.fileName(family, info.style, info.isCff, taken)
                    val tmp = File(dir, "$fileName.tmp")
                    tmp.writeBytes(face)
                    written += tmp
                    // Android's own loader must accept it too, or it would fail later in preview and export.
                    try {
                        Font.Builder(tmp).build()
                    } catch (e: Exception) {
                        throw FontFormatException("Android cannot load this font (${e.message})")
                    }
                    taken += fileName
                    added += LibraryFont(fileName, family, info.style, scriptOverride ?: info.script, source, System.currentTimeMillis())
                }
            } catch (e: Exception) {
                written.forEach { it.delete() }
                throw e
            }
            // Rename into place only once every face is valid. A rename swaps the file, so fonts already open keep theirs.
            added.forEach { File(dir, "${it.file}.tmp").renameTo(File(dir, it.file)); typefaces.remove(keyOf(it.file)) }
            val (merged, replaced) = FontLibraryIndex.merge(library, added)
            val keep = merged.map { it.file }.toSet()
            replaced.filter { it !in keep }.forEach { File(dir, it).delete(); typefaces.remove(keyOf(it)) }
            library = merged
            writeIndex()
            publish()
            added.map { FontEntry(keyOf(it.file), it.file, it.family, it.style, it.source, it.script) }
        }
    }

    private fun writeIndex() {
        val tmp = File(dir, "library.json.tmp")
        tmp.writeText(FontLibraryIndex.encode(library))
        tmp.renameTo(indexFile)
    }

    /** The Google Fonts catalog: cached for a week, refreshed from the network when older or when [force] is set. */
    suspend fun loadCatalog(force: Boolean = false): List<GoogleFamily> = withContext(Dispatchers.IO) {
        val cache = File(context.filesDir, "google-fonts.json")
        val fresh = cache.exists() && System.currentTimeMillis() - cache.lastModified() < CATALOG_MAX_AGE_MS
        val catalog = if (fresh && !force) {
            GoogleFonts.parseCatalog(cache.readText())
        } else {
            runCatching {
                val text = httpText(GoogleFonts.CATALOG_URL)
                GoogleFonts.parseCatalog(text).also { // cache only a catalog that parsed (not a Wi-Fi login page)
                    File(context.filesDir, "google-fonts.json.tmp").apply { writeText(text) }.renameTo(cache)
                }
            }.getOrElse { e -> if (cache.exists()) GoogleFonts.parseCatalog(cache.readText()) else throw e }
        }
        catalog.also { _catalog.value = it }
    }

    /** A tiny Google font holding only the sample characters, for catalog previews (a few KB each, cached). */
    suspend fun preview(family: GoogleFamily): Typeface? {
        val key = "gf:${family.family}"
        typefaces.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val file = File(File(context.cacheDir, "font-previews").apply { mkdirs() }, sha1(family.family) + ".ttf")
                if (!file.exists()) {
                    val css = httpText(GoogleFonts.cssUrl(family, text = GoogleFonts.previewText(family)))
                    val face = FontFiles.faces(httpBytes(GoogleFonts.fontUrl(css) ?: error("no font"))).first()
                    val tmp = File.createTempFile("preview", ".tmp", file.parentFile)
                    tmp.writeBytes(face)
                    tmp.renameTo(file)
                }
                Typeface.Builder(file).build()
            }.getOrNull()?.also { typefaces.put(key, it) }
        }
    }

    /** Loads a font, cached by key. Assets-folder files in WOFF/WOFF2/TTC are converted on the fly. Null if unreadable. */
    suspend fun typeface(key: String): Typeface? {
        typefaces.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(key)
                if (uri.scheme == "file") {
                    Typeface.Builder(File(uri.path!!)).build()
                } else {
                    val bytes = readFontBytes(key, uri) ?: return@runCatching null
                    val face = FontFiles.faces(bytes).first()
                    scripts[key] = FontFiles.info(face).script
                    // Content-addressed, written once via rename: open Typefaces map these files, so never rewrite one.
                    val file = File(File(context.cacheDir, "folder-fonts").apply { mkdirs() }, sha1(key) + "-" + face.size + ".font")
                    if (!file.exists()) {
                        val tmp = File.createTempFile("font", ".tmp", file.parentFile)
                        tmp.writeBytes(face)
                        tmp.renameTo(file)
                    }
                    Typeface.Builder(file).build()
                }
            }.getOrNull()?.also { typefaces.put(key, it) }
        }
    }

    /** The script a font was designed for, known once [typeface] has read it. */
    fun scriptOf(entry: FontEntry): FontScript? = entry.script ?: scripts[entry.key]

    private fun keyOf(file: String) = Uri.fromFile(File(dir, file)).toString()

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    private data class Child(val id: String, val name: String, val isDir: Boolean)

    /** Reads font bytes from either a plain SAF URI or a `#entry=` path inside a linked ZIP archive. */
    private fun readFontBytes(key: String, uri: Uri): ByteArray? {
        val marker = key.indexOf(ZIP_ENTRY_MARKER)
        if (marker < 0) {
            return context.contentResolver.openInputStream(uri)?.use { it.readCapped(MAX_FONT_BYTES) }
        }
        val zipUri = Uri.parse(key.substring(0, marker))
        val targetEntry = URLDecoder.decode(key.substring(marker + ZIP_ENTRY_MARKER.length), "UTF-8")
        return context.contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == targetEntry) {
                        return@use zis.readCapped(MAX_FONT_BYTES)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                null
            }
        }
    }

    /**
     * Lists `fonts/` in the assets folder (or the folder itself when it has no `fonts/`), walking nested subfolders
     * and peeking inside `.zip` archives for font files. Uses raw DocumentsContract queries (one per folder)
     * because DocumentFile does a query per file, which is too slow for large font folders.
     */
    private fun listFolder(): List<FontEntry> {
        val tree = assetsFolder ?: return emptyList()
        val root = DocumentsContract.getTreeDocumentId(tree)
        val fontsDir = children(tree, root).firstOrNull { it.name.equals(FONTS_DIR, ignoreCase = true) && it.isDir }
        val startId = fontsDir?.id ?: root
        val found = ArrayList<Pair<String, String>>()

        fun walk(parentId: String, depth: Int) {
            if (found.size >= MAX_FOLDER_FILES) return
            for (child in children(tree, parentId)) {
                if (found.size >= MAX_FOLDER_FILES) return
                if (child.name.startsWith(".") || child.name == "__MACOSX") continue
                if (child.isDir) {
                    if (depth < MAX_SCAN_DEPTH) walk(child.id, depth + 1)
                } else {
                    val lower = child.name.lowercase()
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id)
                    if (lower.endsWith(".zip")) {
                        found += listZipFonts(docUri)
                    } else if (FONT_EXTS.any { lower.endsWith(it) }) {
                        found += docUri.toString() to child.name
                    }
                }
            }
        }

        walk(startId, 0)
        return FontIndex.build(found.take(MAX_FOLDER_FILES))
    }

    private fun listZipFonts(zipUri: Uri): List<Pair<String, String>> = runCatching {
        val out = ArrayList<Pair<String, String>>()
        context.contentResolver.openInputStream(zipUri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var seen = 0
                var entry = zis.nextEntry
                while (entry != null && seen < MAX_ZIP_ENTRIES && out.size < MAX_FOLDER_FILES) {
                    seen++
                    val name = entry.name
                    if (!entry.isDirectory && !name.startsWith("__MACOSX/") && !name.substringAfterLast('/').startsWith(".")) {
                        val lower = name.lowercase()
                        if (FONT_EXTS.any { lower.endsWith(it) }) {
                            val encoded = URLEncoder.encode(name, "UTF-8")
                            val display = name.substringAfterLast('/')
                            out += "$zipUri$ZIP_ENTRY_MARKER$encoded" to display
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        out
    }.getOrNull() ?: emptyList()

    private fun children(tree: Uri, parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(Child(c.getString(0), c.getString(1) ?: "", c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR))
                    }
                }
            }
        }.getOrNull() ?: emptyList()
    }

    companion object {
        const val KEY_TREE = "assets_tree"
        const val KEY_FAVOURITES = "favourite_fonts"
        const val FONTS_DIR = "fonts"
        const val ZIP_ENTRY_MARKER = "#entry="
        const val MAX_SCAN_DEPTH = 6
        const val MAX_FOLDER_FILES = 2_000
        const val MAX_ZIP_ENTRIES = 500
        const val MAX_SITE_STYLESHEETS = 8
        val FONT_EXTS = listOf(".ttf", ".otf", ".ttc", ".woff", ".woff2")
        const val TYPEFACE_CACHE_SIZE = 96
        const val MAX_FONT_BYTES = 64 * 1024 * 1024
        const val CATALOG_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        const val TIMEOUT_MS = 20_000

        fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        fun httpBytes(url: String): ByteArray {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            try {
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                return conn.inputStream.use { it.readCapped(MAX_FONT_BYTES) }
            } finally {
                conn.disconnect()
            }
        }

        fun httpText(url: String): String = String(httpBytes(url), Charsets.UTF_8)

        fun java.io.InputStream.readCapped(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > limit) throw IOException("file is larger than ${limit / 1024 / 1024} MB")
            }
            return out.toByteArray()
        }
    }
}
