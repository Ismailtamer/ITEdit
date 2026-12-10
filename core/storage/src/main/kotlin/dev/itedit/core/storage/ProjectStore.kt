package dev.itedit.core.storage

import java.util.UUID
import dev.itedit.core.project.ProjectArchive
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.itedit.core.project.BundleLayout
import dev.itedit.core.project.ProjectBundle
import dev.itedit.core.project.ProjectCodec
import dev.itedit.core.project.ProjectDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Creates, opens and saves `.itedit` bundles chosen through SAF, and keeps the recents list and crash journal.
 * The UI obtains folder URIs with `ActivityResultContracts.OpenDocumentTree`.
 */
class ProjectStore(private val context: Context, private val db: ProjectDatabase) {

    val recents: Flow<List<RecentProject>> = db.recentProjects().observeAll()

    private val prefs = context.getSharedPreferences("projects", Context.MODE_PRIVATE)

    /**
     * The folder new projects go into, remembered from the last [create] so "New project" can go straight to
     * the media picker. Null when none was chosen yet or the app lost write access to it.
     */
    val projectsFolder: Uri?
        get() {
            val saved = prefs.getString(KEY_PROJECTS_FOLDER, null) ?: return null
            return Uri.parse(saved).takeIf { uri ->
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } &&
                    DocumentFile.fromTreeUri(context, uri)?.let { it.exists() && it.canWrite() } == true
            }
        }

    fun setProjectsFolder(tree: Uri) {
        persist(tree)
        prefs.edit().putString(KEY_PROJECTS_FOLDER, tree.toString()).apply()
    }

    /**
     * Where "Copy media" puts copies; null means inside each project's own folder (`media/`). Kept until the user
     * picks another folder or goes back to the project folder.
     */
    val mediaCopyFolder: Uri?
        get() {
            val saved = prefs.getString(KEY_MEDIA_COPY_FOLDER, null) ?: return null
            return Uri.parse(saved).takeIf { uri ->
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            }
        }

    fun setMediaCopyFolder(tree: Uri?) {
        if (tree == null) {
            prefs.edit().remove(KEY_MEDIA_COPY_FOLDER).apply()
        } else {
            persist(tree)
            prefs.edit().putString(KEY_MEDIA_COPY_FOLDER, tree.toString()).apply()
        }
    }

    /** A folder's name as a file manager shows it. */
    fun folderName(tree: Uri): String = DocumentFile.fromTreeUri(context, tree)?.name ?: tree.lastPathSegment.orEmpty()

    fun forgetProjectsFolder() {
        prefs.edit().remove(KEY_PROJECTS_FOLDER).apply()
    }

    /** Create `<name>.itedit` inside the user-picked [parentTreeUri] and write the first save. */
    suspend fun create(parentTreeUri: Uri, doc: ProjectDocument): Uri = withContext(Dispatchers.IO) {
        setProjectsFolder(parentTreeUri)
        val parent = DocumentFile.fromTreeUri(context, parentTreeUri) ?: throw FileNotFoundException("$parentTreeUri")
        // Never reuse an existing folder: that would overwrite another project.
        val folderName = uniqueName(sanitize(doc.name)) { parent.findFile(it + BundleLayout.EXTENSION) != null } +
            BundleLayout.EXTENSION
        val folder = parent.createDirectory(folderName) ?: throw FileNotFoundException("Cannot create $folderName")
        ProjectBundle(SafBundleFiles(context, folder)).save(doc)
        touchRecent(folder.uri, doc)
        folder.uri
    }

    /** Open a bundle. Returns the journal snapshot instead if it is newer than the saved file (crash recovery). */
    suspend fun open(bundleUri: Uri): Opened = withContext(Dispatchers.IO) {
        val folder = folderOf(bundleUri)
        val loaded = ProjectBundle(SafBundleFiles(context, folder)).load()
        val journal = db.journal().latest(loaded.document.id)
            ?.let { runCatching { ProjectCodec.decode(it.documentJson) }.getOrNull() }
            ?.takeIf { it.modifiedAtMs > loaded.document.modifiedAtMs }
        val doc = journal ?: loaded.document
        touchRecent(folder.uri, doc)
        Opened(doc, recoveredFromJournal = journal != null, recoveredFromBackup = loaded.recoveredFromBackup)
    }

    suspend fun save(bundleUri: Uri, doc: ProjectDocument) = withContext(Dispatchers.IO) {
        val folder = folderOf(bundleUri)
        ProjectBundle(SafBundleFiles(context, folder)).save(doc)
        db.journal().clear(doc.id)
        touchRecent(folder.uri, doc)
    }

    /**
     * Writes [doc] and its media to the `.itedit.zip` at [destination] (P2-16). [playable] is the same document
     * with every reachable media item resolved to a readable URI; the rest are left as references.
     */
    suspend fun exportArchive(
        doc: ProjectDocument,
        playable: ProjectDocument,
        destination: Uri,
        onProgress: (Int, Int) -> Unit,
    ): ProjectArchive.Written = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val out = resolver.openOutputStream(destination, "wt") ?: throw FileNotFoundException("Can't write there")
        out.use {
            ProjectArchive.write(doc, it, { ref ->
                val m = playable.mediaById(ref.id)?.takeIf { p -> p.bundledPath == null } ?: return@write null
                resolver.openInputStream(Uri.parse(m.originalUri))
            }, onProgress)
        }
    }

    /**
     * Unpacks an archive into a new `<name>.itedit` folder inside [parentTreeUri] (name from the archive's file
     * name) and opens nothing: returns the new bundle URI and document. A failed import removes the half-made folder.
     */
    suspend fun importArchive(parentTreeUri: Uri, archive: Uri): Pair<Uri, ProjectDocument> =
        withContext(Dispatchers.IO) {
            val name = DocumentFile.fromSingleUri(context, archive)?.name
                ?.removeSuffix(".zip")?.removeSuffix(BundleLayout.EXTENSION)?.ifBlank { null } ?: "Imported project"
            val parent = DocumentFile.fromTreeUri(context, parentTreeUri) ?: throw FileNotFoundException("$parentTreeUri")
            val folderName = uniqueName(sanitize(name)) { parent.findFile(it + BundleLayout.EXTENSION) != null } +
                BundleLayout.EXTENSION
            val folder = parent.createDirectory(folderName) ?: throw FileNotFoundException("Cannot create $folderName")
            try {
                val media = folder.createDirectory(BundleLayout.MEDIA_DIR) ?: error("Cannot create media folder")
                val input = context.contentResolver.openInputStream(archive) ?: throw FileNotFoundException("$archive")
                val doc = input.use {
                    ProjectArchive.read(it, UUID.randomUUID().toString()) { file ->
                        val target = media.createFile("application/octet-stream", file) ?: error("Cannot create $file")
                        val stream = context.contentResolver.openOutputStream(target.uri, "w") ?: error("Cannot write $file")
                        stream to (target.name ?: file)
                    }
                }.let { it.copy(name = name, modifiedAtMs = System.currentTimeMillis()) }
                ProjectBundle(SafBundleFiles(context, folder)).save(doc)
                touchRecent(folder.uri, doc)
                folder.uri to doc
            } catch (e: Exception) {
                folder.delete()
                throw e
            }
        }

    /** Record an unsaved state after an edit. Cheap enough to call on every edit (one row, trimmed). */
    suspend fun journal(doc: ProjectDocument, seq: Long) {
        db.journal().append(JournalEntry(doc.id, seq, ProjectCodec.encode(doc), System.currentTimeMillis()))
        db.journal().trim(doc.id, keep = JOURNAL_KEEP)
    }

    private fun folderOf(uri: Uri): DocumentFile =
        DocumentFile.fromTreeUri(context, uri)?.takeIf { it.isDirectory } ?: throw FileNotFoundException("$uri")

    private suspend fun touchRecent(uri: Uri, doc: ProjectDocument) {
        db.recentProjects().upsert(
            RecentProject(doc.id, doc.name, uri.toString(), System.currentTimeMillis(), doc.timeline.durationUs),
        )
    }

    private fun persist(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(treeUri, flags) }
    }

    data class Opened(val document: ProjectDocument, val recoveredFromJournal: Boolean, val recoveredFromBackup: Boolean)

    companion object {
        const val JOURNAL_KEEP = 20
        private const val KEY_PROJECTS_FOLDER = "projects_folder"
        private const val KEY_MEDIA_COPY_FOLDER = "media_copy_folder"
        internal fun sanitize(name: String): String =
            name.replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), "_").trim().ifEmpty { "Untitled" }.take(80)

        internal fun uniqueName(base: String, taken: (String) -> Boolean): String {
            if (!taken(base)) return base
            var n = 2
            while (taken("$base ($n)")) n++
            return "$base ($n)"
        }
    }
}
