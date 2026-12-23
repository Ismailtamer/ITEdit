package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import dev.itedit.core.project.CubeLut
import java.io.File

/** One look in the Color panel's LUT list. */
data class LutEntry(val id: String, val name: String)

/**
 * Bundled looks (`.cube` files in the `luts` assets folder, ids "asset:<file>") and imported `.cube` files copied into app storage
 * (ids "file:<file>"). Parsed LUTs are cached; a missing or broken LUT loads as null and is skipped in render.
 */
class LutLibrary(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "luts")

    fun list(): List<LutEntry> {
        val bundled = app.assets.list(ASSET_DIR).orEmpty().filter { it.endsWith(".cube") }.sorted()
            .map { LutEntry("$ASSET$it", prettyName(it)) }
        val imported = dir.listFiles { f -> f.extension.equals("cube", true) }.orEmpty().sortedBy { it.name }
            .map { LutEntry("$FILE${it.name}", prettyName(it.name)) }
        return bundled + imported
    }

    fun load(id: String): CubeLut? {
        synchronized(cache) { cache.get(id)?.let { return it } }
        val text = runCatching {
            when {
                id.startsWith(ASSET) -> app.assets.open("$ASSET_DIR/${id.removePrefix(ASSET)}").bufferedReader().use { it.readText() }
                id.startsWith(FILE) -> File(dir, File(id.removePrefix(FILE)).name).readText()
                else -> null
            }
        }.getOrNull() ?: return null
        val lut = runCatching { CubeLut.parse(text) }.getOrNull() ?: return null
        synchronized(cache) { cache.put(id, lut) }
        return lut
    }

    /** Copies a user-picked `.cube` into app storage after checking it parses. Returns its id. */
    fun import(uri: Uri): String {
        val displayName = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "look.cube"
        val text = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalArgumentException("Can't read $displayName")
        CubeLut.parse(text)
        dir.mkdirs()
        val safe = displayName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_").take(60).ifBlank { "look" }
        File(dir, "$safe.cube").writeText(text)
        synchronized(cache) { cache.remove("$FILE$safe.cube") }
        return "$FILE$safe.cube"
    }

    /** Stores generated `.cube` [text] (for example a colour match) under [name] and returns its id. */
    fun save(name: String, text: String): String {
        CubeLut.parse(text)
        dir.mkdirs()
        val safe = name.replace(Regex("[^A-Za-z0-9 _-]"), "_").take(60).ifBlank { "look" }
        File(dir, "$safe.cube").writeText(text)
        synchronized(cache) { cache.remove("$FILE$safe.cube") }
        return "$FILE$safe.cube"
    }

    companion object {
        private const val ASSET_DIR = "luts"
        const val ASSET = "asset:"
        const val FILE = "file:"
        private val cache = LruCache<String, CubeLut>(8)

        fun prettyName(file: String): String = file.substringBeforeLast('.').replace('_', ' ')
            .split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}
