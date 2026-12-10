package dev.itedit.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import dev.itedit.core.project.MediaCandidate
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.MediaResolution
import dev.itedit.core.project.MediaResolver
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.Relink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Finds where each media item can be read right now (P1-10), scans a folder for relink candidates,
 * and copies sources into the bundle ("Collect media").
 */
class MediaLocator(context: Context) {

    private val context = context.applicationContext

    /** Playable URI per media id, and the items that could not be found anywhere. */
    data class Located(val uris: Map<String, String>, val missing: List<MediaRef>)

    suspend fun locate(bundleUri: Uri?, doc: ProjectDocument): Located = withContext(Dispatchers.IO) {
        val mediaDir = bundleUri?.let { DocumentFile.fromTreeUri(context, it) }?.findFile(MEDIA_DIR)
        val uris = HashMap<String, String>()
        val missing = ArrayList<MediaRef>()
        for (ref in doc.media) {
            var bundled: Uri? = null
            val resolution = MediaResolver.resolve(
                ref,
                bundleHas = { path ->
                    bundled = mediaDir?.findFile(path.substringAfterLast('/'))?.uri
                    bundled != null
                },
                uriReadable = ::readable,
            )
            when (resolution) {
                is MediaResolution.Bundled -> uris[ref.id] = bundled.toString()
                is MediaResolution.Original -> uris[ref.id] = resolution.uri
                is MediaResolution.Missing -> missing += ref
            }
        }
        Located(uris, missing)
    }

    /** Lists files under [treeUri] (a few levels deep) as relink candidates. Keeps a read grant on the folder. */
    suspend fun scan(treeUri: Uri): List<MediaCandidate> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val out = ArrayList<MediaCandidate>()
        val queue = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(treeUri) to 0))
        while (queue.isNotEmpty() && out.size < MAX_FILES) {
            currentCoroutineContext().ensureActive()
            val (parent, depth) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            runCatching {
                context.contentResolver.query(children, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < MAX_DEPTH) queue.addLast(id to depth + 1)
                        } else {
                            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                            out += MediaCandidate(uri, c.getString(1) ?: "", if (c.isNull(3)) -1 else c.getLong(3), 0)
                        }
                    }
                }
            }
        }
        out
    }

    /**
     * Copies every readable, not-yet-copied source and returns the updated document. By default copies go into
     * `<bundle>/media/` and get `bundledPath`. With [targetTree] (a folder the user chose), they go into
     * `<targetTree>/<project name>/` and the media points at the copy instead of the original. Items that fail
     * to copy are left as they were and counted in the result.
     */
    suspend fun collect(
        bundleUri: Uri,
        doc: ProjectDocument,
        uris: Map<String, String>,
        targetTree: Uri? = null,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Pair<ProjectDocument, Int> = withContext(Dispatchers.IO) {
        val dir = if (targetTree != null) {
            val root = DocumentFile.fromTreeUri(context, targetTree) ?: error("The chosen folder is not available")
            val sub = doc.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "ITEdit media" }
            root.findFile(sub) ?: root.createDirectory(sub) ?: error("Cannot create a folder in the chosen folder")
        } else {
            val bundle = DocumentFile.fromTreeUri(context, bundleUri) ?: error("Project folder is not available")
            bundle.findFile(MEDIA_DIR) ?: bundle.createDirectory(MEDIA_DIR) ?: error("Cannot create media folder")
        }
        val todo = doc.media.filter { m ->
            m.bundledPath == null && m.id in uris && (targetTree == null || !m.originalUri.startsWith("$targetTree/"))
        }
        var failed = 0
        val paths = HashMap<String, String>()
        todo.forEachIndexed { i, ref ->
            currentCoroutineContext().ensureActive()
            onProgress(i, todo.size)
            val name = Relink.collectedName(ref)
            val ok = runCatching {
                dir.findFile(name)?.delete()
                val target = dir.createFile("application/octet-stream", name) ?: error("Cannot create $name")
                context.contentResolver.openInputStream(Uri.parse(uris.getValue(ref.id))).use { input ->
                    context.contentResolver.openOutputStream(target.uri, "w").use { output ->
                        requireNotNull(input).copyTo(requireNotNull(output))
                    }
                }
                // Some providers append an extension to the name; record what was really created.
                paths[ref.id] = if (targetTree != null) target.uri.toString() else "$MEDIA_DIR/${target.name ?: name}"
            }.isSuccess
            if (!ok) failed++
        }
        onProgress(todo.size, todo.size)
        doc.copy(
            media = doc.media.map { m ->
                paths[m.id]?.let { if (targetTree != null) m.copy(originalUri = it) else m.copy(bundledPath = it) } ?: m
            },
        ) to failed
    }

    private fun readable(uri: String): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
    }.getOrDefault(false)

    private companion object {
        const val MEDIA_DIR = "media"
        const val MAX_DEPTH = 3
        const val MAX_FILES = 5_000
    }
}
