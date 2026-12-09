package dev.itedit.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import dev.itedit.core.project.ImportType
import dev.itedit.core.project.MediaTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A subtitle or font file found in the user's files folder. */
data class ShelfFile(val uri: Uri, val name: String, val folder: String, val sizeBytes: Long, val modifiedMs: Long)

/**
 * Backs the picker's "Files" tab. Android only lets apps list photos, videos and music, so subtitle files
 * (SRT, VTT, ASS, SSA, SBV) and fonts are listed from one folder the user picks once (often Download).
 * The folder and its first two levels of subfolders are scanned; newest files first.
 */
class FileShelf(context: Context) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("picker", Context.MODE_PRIVATE)

    val folder: Uri? get() = prefs.getString(KEY_TREE, null)?.let(Uri::parse)

    fun setFolder(tree: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        prefs.edit().putString(KEY_TREE, tree.toString()).apply()
    }

    suspend fun list(): List<ShelfFile> = withContext(Dispatchers.IO) {
        val tree = folder ?: return@withContext emptyList()
        val found = mutableListOf<ShelfFile>()
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return@withContext emptyList()
        fun walk(parentId: String, path: String, depth: Int) {
            for (row in children(tree, parentId)) {
                if (found.size >= MAX_FILES) return
                if (row.isDir) {
                    if (depth < MAX_DEPTH) walk(row.id, if (path.isEmpty()) row.name else "$path/${row.name}", depth + 1)
                } else if (MediaTypes.classify(row.mime, row.name).let { it == ImportType.SUBTITLE || it == ImportType.FONT }) {
                    found += ShelfFile(DocumentsContract.buildDocumentUriUsingTree(tree, row.id), row.name, path, row.size, row.modified)
                }
            }
        }
        walk(rootId, "", 0)
        found.sortedByDescending { it.modifiedMs }
    }

    private data class Row(val id: String, val name: String, val mime: String?, val size: Long, val modified: Long) {
        val isDir get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    private fun children(tree: Uri, parentId: String): List<Row> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            Row(
                                id = c.getString(0),
                                name = c.getString(1) ?: "",
                                mime = c.getString(2),
                                size = if (c.isNull(3)) -1 else c.getLong(3),
                                modified = if (c.isNull(4)) 0 else c.getLong(4),
                            ),
                        )
                    }
                }
            }
        }.getOrNull() ?: emptyList()
    }

    private companion object {
        const val KEY_TREE = "files_tree"
        const val MAX_DEPTH = 2
        const val MAX_FILES = 2_000
    }
}
