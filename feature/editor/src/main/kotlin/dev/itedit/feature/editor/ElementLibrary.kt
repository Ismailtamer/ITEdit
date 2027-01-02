package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import com.caverock.androidsvg.SVG
import dev.itedit.core.media.StickerFrames
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.font.FontFiles
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.GoogleFamily
import dev.itedit.core.project.font.GoogleFonts
import dev.itedit.core.storage.FontLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Elements and text templates (P3-06e). Starts from the curated catalog shipped in the APK, merged with the full
 * catalog CI publishes weekly (fetched when the Elements sheet opens, at most once a day, and kept for offline use).
 * Pictures download on first use into `files/stickers` (SVGs drawn to PNG there) and work offline after that.
 */
internal class ElementLibrary(private val context: Context) {
    private val dir = File(context.filesDir, "stickers").apply { mkdirs() }
    private val cacheFile = File(context.filesDir, "catalog/catalog.json")
    private val builtin: ElementCatalog by lazy {
        context.assets.open("catalog/builtin.json").use { ElementCatalog.parse(it.readBytes().decodeToString()) }
    }
    private val downloads = Mutex()

    private val _catalog = MutableStateFlow<ElementCatalog?>(null)
    val catalog: StateFlow<ElementCatalog?> = _catalog.asStateFlow()

    /** Bumped after each finished download, so previews redraw. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Sticker pictures for the editor preview and panels (main thread). */
    val frames = StickerFrames(dir)

    /** Loads the catalog: shipped + cached online copy, then the network when the copy is a day old or [force]. */
    suspend fun load(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val cached = runCatching { ElementCatalog.parse(cacheFile.readText()) }.getOrNull()
        _catalog.value = cached?.let(builtin::mergedWith) ?: builtin
        val stale = cached == null || System.currentTimeMillis() - cacheFile.lastModified() > MAX_AGE_MS
        if (!stale && !force) return@withContext true
        runCatching {
            val text = FontLibrary.httpText(CATALOG_URL)
            val online = ElementCatalog.parse(text) // only a catalog that parses is kept (not a Wi-Fi login page)
            cacheFile.parentFile?.mkdirs()
            File(cacheFile.path + ".tmp").apply { writeText(text) }.renameTo(cacheFile)
            _catalog.value = builtin.mergedWith(online)
        }.isSuccess
    }

    fun isReady(key: String): Boolean = File(dir, ElementCatalog.fileName(key)).exists()

    /** Downloads [key] unless cached. False when offline or the file is unreadable. */
    suspend fun ensure(key: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(dir, ElementCatalog.fileName(key))
        if (file.exists()) return@withContext true
        downloads.withLock {
            if (file.exists()) return@withLock true
            val url = (_catalog.value ?: builtin).url(key) ?: builtin.url(key) ?: return@withLock false
            runCatching {
                val bytes = FontLibrary.httpBytes(url)
                val tmp = File(dir, file.name + ".tmp")
                if (key.endsWith(".svg", ignoreCase = true)) {
                    val bitmap = rasterize(SVG.getFromString(bytes.decodeToString()))
                    tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } else {
                    tmp.writeBytes(bytes)
                }
                check(tmp.renameTo(file))
            }.isSuccess.also { if (it) _version.update { v -> v + 1 } }
        }
    }

    /** Copies a user-picked animated GIF into the sticker cache and returns it as an item (null when it isn't a readable GIF). */
    suspend fun importGif(uri: android.net.Uri): ElementCatalog.Item? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val gif = dev.itedit.core.project.GifDecoder(bytes) // reject anything that isn't a GIF
            val key = "user/" + FontLibrary.sha1(bytes.contentHashCode().toString() + bytes.size) + ".gif"
            File(dir, ElementCatalog.fileName(key)).writeBytes(bytes)
            _version.update { v -> v + 1 }
            ElementCatalog.Item("user", key.removePrefix("user/"), "GIF", emptyList(), emptyList(), gif.width.toFloat() / gif.height)
        }.getOrNull()
    }

    suspend fun ensureAll(keys: Collection<String>) {
        for (k in keys) ensure(k)
    }

    /**
     * A tiny subset of a template's Google font holding just its words, for the template thumbnails (a few KB
     * each, cached). Null when offline.
     */
    suspend fun previewFont(t: ElementCatalog.Template): Typeface? = withContext(Dispatchers.IO) {
        val family = t.font ?: return@withContext null
        val text = (listOf(t.style.text) + t.style.blocks.map { it.text }).joinToString("").toSet().joinToString("")
        val file = File(File(context.cacheDir, "template-previews").apply { mkdirs() }, FontLibrary.sha1(family + text) + ".ttf")
        runCatching {
            if (!file.exists()) {
                val css = FontLibrary.httpText(GoogleFonts.cssUrl(googleFamily(t), text = text))
                val face = FontFiles.faces(FontLibrary.httpBytes(GoogleFonts.fontUrl(css) ?: error("no font"))).first()
                File(file.path + ".tmp").apply { writeBytes(face) }.renameTo(file)
            }
            Typeface.Builder(file).build()
        }.getOrNull()
    }

    private fun rasterize(svg: SVG): Bitmap {
        val w = svg.documentViewBox?.width() ?: svg.documentWidth.takeIf { it > 0 } ?: 1f
        val h = svg.documentViewBox?.height() ?: svg.documentHeight.takeIf { it > 0 } ?: 1f
        val scale = MAX_SIDE / max(w, h)
        val bw = (w * scale).roundToInt().coerceAtLeast(1)
        val bh = (h * scale).roundToInt().coerceAtLeast(1)
        svg.setDocumentWidth(bw.toFloat())
        svg.setDocumentHeight(bh.toFloat())
        return Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
    }

    companion object {
        /** Published by .github/workflows/catalog.yml. */
        const val CATALOG_URL = "https://raw.githubusercontent.com/ismailtamer/itedit/catalog-data/catalog.json"
        const val MAX_AGE_MS = 24L * 60 * 60 * 1000
        const val MAX_SIDE = 512f

        /** Enough of a Google Fonts family for the CSS2 API (regular weight). */
        fun googleFamily(t: ElementCatalog.Template) = googleFamily(t.font.orEmpty(), ElementCatalog.hasArabic(t.style.text))

        fun googleFamily(family: String, arabic: Boolean) = GoogleFamily(
            family = family,
            category = "",
            script = if (arabic) FontScript.ARABIC else FontScript.LATIN,
            subsets = emptyList(),
            weights = listOf(400),
            italicWeights = emptyList(),
            popularity = 0,
        )
    }
}
