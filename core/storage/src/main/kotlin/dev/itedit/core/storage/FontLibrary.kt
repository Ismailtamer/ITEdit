package dev.itedit.core.storage

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import android.util.LruCache
import dev.itedit.core.project.FontEntry
import dev.itedit.core.project.FontIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Fonts from the user's "ITEdit Assets" folder (.ttf and .otf files in its `fonts` subfolder, see docs/ARCHITECTURE.md).
 * The folder is picked once with OpenDocumentTree; its URI and read grant are persisted.
 */
class FontLibrary(context: Context) {

    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("assets", Context.MODE_PRIVATE)
    private val typefaces = LruCache<String, Typeface>(TYPEFACE_CACHE_SIZE)

    private val _fonts = MutableStateFlow<List<FontEntry>>(emptyList())
    val fonts: StateFlow<List<FontEntry>> = _fonts.asStateFlow()

    val assetsFolder: Uri? get() = prefs.getString(KEY_TREE, null)?.let(Uri::parse)

    fun setAssetsFolder(tree: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.edit().putString(KEY_TREE, tree.toString()).apply()
    }

    /**
     * Re-lists `fonts/` in the assets folder. Uses raw DocumentsContract queries (one per folder) because
     * DocumentFile does a query per file, which is too slow for large font folders.
     */
    suspend fun refresh(): List<FontEntry> = withContext(Dispatchers.IO) {
        val tree = assetsFolder ?: return@withContext emptyList<FontEntry>().also { _fonts.value = it }
        val root = DocumentsContract.getTreeDocumentId(tree)
        val fontsDir = children(tree, root).firstOrNull { it.name.equals(FONTS_DIR, ignoreCase = true) && it.isDir }
        // Fonts dropped straight into the assets folder count too, so a flat folder still works.
        val files = (fontsDir?.let { children(tree, it.id) } ?: children(tree, root)).filterNot { it.isDir }
        val entries = FontIndex.build(
            files.map { DocumentsContract.buildDocumentUriUsingTree(tree, it.id).toString() to it.name },
        )
        _fonts.value = entries
        entries
    }

    /** Loads a font, cached by document URI. Returns null for unreadable or invalid files. */
    suspend fun typeface(key: String): Typeface? {
        typefaces.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openFileDescriptor(Uri.parse(key), "r")?.use { pfd ->
                    Typeface.Builder(pfd.fileDescriptor).build()
                }
            }.getOrNull()?.also { typefaces.put(key, it) }
        }
    }

    private data class Child(val id: String, val name: String, val isDir: Boolean)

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

    private companion object {
        const val KEY_TREE = "assets_tree"
        const val FONTS_DIR = "fonts"
        const val TYPEFACE_CACHE_SIZE = 64
    }
}
