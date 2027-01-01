package dev.itedit.core.storage

import java.util.UUID
import dev.itedit.core.project.ProjectArchive
import dev.itedit.core.project.LibraryBackup
import java.io.OutputStream
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.itedit.core.project.BundleLayout
import dev.itedit.core.project.HistoryCodec
import dev.itedit.core.project.ProjectBundle
import dev.itedit.core.project.ProjectCodec
import dev.itedit.core.project.ProjectDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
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
        touchRecent(folder.uri, doc, changed = false)
        Opened(doc, recoveredFromJournal = journal != null, recoveredFromBackup = loaded.recoveredFromBackup)
    }

    /** Undo/redo stacks saved beside project.json; null when absent or unreadable. */
    suspend fun loadHistory(bundleUri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching { SafBundleFiles(context, folderOf(bundleUri)).readText(HistoryCodec.FILE) }.getOrNull()
    }

    suspend fun saveHistory(bundleUri: Uri, text: String) = withContext(Dispatchers.IO) {
        runCatching { SafBundleFiles(context, folderOf(bundleUri)).writeText(HistoryCodec.FILE, text) }
    }

    suspend fun save(bundleUri: Uri, doc: ProjectDocument) = withContext(Dispatchers.IO) {
        val folder = folderOf(bundleUri)
        ProjectBundle(SafBundleFiles(context, folder)).save(doc)
        db.journal().clear(doc.id)
        touchRecent(folder.uri, doc)
        markChanged()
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
     * Unpacks an archive into a new `<name>.itedit` folder inside [parentTreeUri] (name from [projectName], else the archive's file
     * name) and opens nothing: returns the new bundle URI and document. A failed import removes the half-made folder.
     */
    suspend fun importArchive(parentTreeUri: Uri, archive: Uri, projectName: String? = null): Pair<Uri, ProjectDocument> =
        withContext(Dispatchers.IO) {
            val name = projectName?.ifBlank { null } ?: DocumentFile.fromSingleUri(context, archive)?.name
                ?.removeSuffix(".zip")?.removeSuffix(BundleLayout.EXTENSION)?.ifBlank { null } ?: "Imported project"
            val parent = DocumentFile.fromTreeUri(context, parentTreeUri) ?: throw FileNotFoundException("$parentTreeUri")
            val folderName = uniqueName(sanitize(name)) { parent.findFile(it + BundleLayout.EXTENSION) != null } +
                BundleLayout.EXTENSION
            val folder = parent.createDirectory(folderName) ?: throw FileNotFoundException("Cannot create $folderName")
            try {
                val media = folder.createDirectory(BundleLayout.MEDIA_DIR) ?: error("Cannot create media folder")
                val input = context.contentResolver.openInputStream(archive) ?: throw FileNotFoundException("$archive")
                val doc = input.use {
                    ProjectArchive.read(it, UUID.randomUUID().toString(), mediaSink(media))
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

    /** Writes archive media into [media] under the name the provider really used. */
    private fun mediaSink(media: DocumentFile): (String) -> Pair<OutputStream, String> = { file ->
        val target = media.createFile("application/octet-stream", file) ?: error("Cannot create $file")
        val stream = context.contentResolver.openOutputStream(target.uri, "w") ?: error("Cannot write $file")
        stream to (target.name ?: file)
    }

    private suspend fun touchRecent(
        uri: Uri,
        doc: ProjectDocument,
        folder: String? = null,
        isTemplate: Boolean? = null,
        changed: Boolean = true,
    ) {
        if (changed) markChanged()
        val old = db.recentProjects().get(doc.id)
        db.recentProjects().upsert(
            RecentProject(
                doc.id, doc.name, uri.toString(), System.currentTimeMillis(), doc.timeline.durationUs,
                folder = folder ?: old?.folder.orEmpty(),
                trashedAtMs = old?.trashedAtMs,
                isTemplate = isTemplate ?: old?.isTemplate ?: false,
                modifiedAtMs = doc.modifiedAtMs,
                createdAtMs = doc.createdAtMs,
            ),
        )
    }

    // ---- Home-screen library ---------------------------------------------------------------------------------

    /** Reads a bundle's saved document without touching the recents list (covers, archives, renames). */
    suspend fun load(bundleUri: Uri): ProjectDocument = withContext(Dispatchers.IO) {
        ProjectBundle(SafBundleFiles(context, folderOf(bundleUri))).load().document
    }

    suspend fun setFolder(ids: List<String>, folder: String) = db.recentProjects().setFolder(ids, folder).also { markChanged() }

    suspend fun trash(ids: List<String>) = db.recentProjects().setTrashed(ids, System.currentTimeMillis()).also { markChanged() }

    suspend fun restore(ids: List<String>) = db.recentProjects().setTrashed(ids, null).also { markChanged() }

    /**
     * Deletes the `.itedit` folder (project file and copied media; original media stay) and forgets the project.
     * Returns false when the folder could not be deleted; the project is forgotten either way.
     */
    suspend fun deleteForever(project: RecentProject): Boolean = withContext(Dispatchers.IO) {
        val deleted = runCatching { folderOf(Uri.parse(project.bundleUri)).delete() }.getOrDefault(false)
        db.recentProjects().delete(project.projectId)
        db.journal().clear(project.projectId)
        markChanged()
        deleted
    }

    /** Saves the new name inside the bundle (the folder name on disk stays) and in the list. */
    suspend fun rename(project: RecentProject, name: String) = withContext(Dispatchers.IO) {
        val uri = Uri.parse(project.bundleUri)
        val bundle = ProjectBundle(SafBundleFiles(context, folderOf(uri)))
        val doc = bundle.load().document.copy(name = name)
        bundle.save(doc)
        db.recentProjects().get(project.projectId)?.let { db.recentProjects().upsert(it.copy(name = name)) }
        markChanged()
    }

    /**
     * Copies [project]'s bundle (project file and copied media, not proxies or backups) into the projects folder
     * as a new project with its own id. Returns the new bundle URI and document.
     */
    suspend fun duplicate(project: RecentProject, name: String, asTemplate: Boolean): Pair<Uri, ProjectDocument> =
        withContext(Dispatchers.IO) {
            val parentUri = projectsFolder ?: throw IllegalStateException("Choose where projects are saved first")
            val parent = DocumentFile.fromTreeUri(context, parentUri) ?: throw FileNotFoundException("$parentUri")
            val source = folderOf(Uri.parse(project.bundleUri))
            val folderName = uniqueName(sanitize(name)) { parent.findFile(it + BundleLayout.EXTENSION) != null } +
                BundleLayout.EXTENSION
            val folder = parent.createDirectory(folderName) ?: throw FileNotFoundException("Cannot create $folderName")
            try {
                copyTree(source, folder, skip = setOf(BundleLayout.PROJECT_TMP, BundleLayout.PROJECT_BAK, BundleLayout.PROXY_DIR))
                val bundle = ProjectBundle(SafBundleFiles(context, folder))
                val now = System.currentTimeMillis()
                val doc = bundle.load().document
                    .copy(id = UUID.randomUUID().toString(), name = name, createdAtMs = now, modifiedAtMs = now)
                bundle.save(doc)
                touchRecent(folder.uri, doc, folder = project.folder, isTemplate = asTemplate)
                folder.uri to doc
            } catch (e: Exception) {
                folder.delete()
                throw e
            }
        }

    private fun copyTree(from: DocumentFile, to: DocumentFile, skip: Set<String>) {
        for (child in from.listFiles()) {
            val name = child.name ?: continue
            if (name in skip) continue
            if (child.isDirectory) {
                copyTree(child, to.createDirectory(name) ?: error("Cannot create $name"), emptySet())
            } else {
                val target = to.createFile("application/octet-stream", name) ?: error("Cannot create $name")
                val resolver = context.contentResolver
                (resolver.openInputStream(child.uri) ?: throw FileNotFoundException(name)).use { input ->
                    (resolver.openOutputStream(target.uri, "w") ?: error("Cannot write $name")).use { input.copyTo(it) }
                }
                // Some providers append an extension for the MIME type; keep the exact name the bundle expects.
                if (target.name != name) target.renameTo(name)
            }
        }
    }

    /** Home list look, remembered between launches. */
    var homeGrid: Boolean
        get() = prefs.getBoolean(KEY_HOME_GRID, true)
        set(value) = prefs.edit().putBoolean(KEY_HOME_GRID, value).apply()

    var homeSort: String?
        get() = prefs.getString(KEY_HOME_SORT, null)
        set(value) = prefs.edit().putString(KEY_HOME_SORT, value).apply()

    /** Newest update the user has seen in the Home bell (ISO text; empty = never opened). */
    var updatesSeen: String
        get() = prefs.getString(KEY_UPDATES_SEEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_UPDATES_SEEN, value).apply()

    // ---- Whole-library backup (usually a file in Google Drive) -----------------------------------------------

    /** The backup file chosen with `CreateDocument`; null until chosen, or once write access to it was lost. */
    val backupFile: Uri?
        get() {
            val saved = prefs.getString(KEY_BACKUP_FILE, null) ?: return null
            return Uri.parse(saved).takeIf { uri ->
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            }
        }

    fun setBackupFile(file: Uri) {
        persist(file)
        prefs.edit().putString(KEY_BACKUP_FILE, file.toString()).putLong(KEY_LAST_BACKUP, 0).apply()
    }

    /** The backup file's name and where it is (e.g. "ITEdit backup.zip"), for the settings sheet. */
    fun backupFileName(file: Uri): String = DocumentFile.fromSingleUri(context, file)?.name ?: LibraryBackup.FILE_NAME

    var autoBackup: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BACKUP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_BACKUP, value).apply()

    /** Also pack gallery videos and photos (big). Off: only project files and media that exist nowhere else. */
    var backupAllMedia: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_ALL_MEDIA, false)
        set(value) = prefs.edit().putBoolean(KEY_BACKUP_ALL_MEDIA, value).putLong(KEY_LAST_BACKUP, 0).apply()

    val lastBackupAtMs: Long get() = prefs.getLong(KEY_LAST_BACKUP, 0)

    /** True when automatic backup is on, a file is chosen and something changed since the last backup. */
    val backupDue: Boolean
        get() = autoBackup && prefs.getLong(KEY_LAST_CHANGE, 1) > lastBackupAtMs && backupFile != null

    private fun markChanged() = prefs.edit().putLong(KEY_LAST_CHANGE, System.currentTimeMillis()).apply()

    /**
     * Writes every project in the library (trash and templates too) to [backupFile]. Project files and media
     * that live only on this phone (copied media, voiceovers, speech, freeze frames, processed clips) always go
     * in; gallery media only with [backupAllMedia]. Projects whose folder can't be read are left out.
     */
    suspend fun backUp(onProgress: (Int) -> Unit): LibraryBackup.Written = withContext(Dispatchers.IO) {
        val target = backupFile ?: throw IllegalStateException("Choose where to keep the backup first")
        val started = System.currentTimeMillis()
        val rows = db.recentProjects().all()
        val folders = rows.associate { it.projectId to Uri.parse(it.bundleUri) }
        val index = LibraryBackup.Index(
            createdAtMs = started,
            projects = rows.map { LibraryBackup.Entry(it.projectId, it.name, it.folder, it.isTemplate, it.trashedAtMs) },
        )
        val allMedia = backupAllMedia
        val resolver = context.contentResolver
        // Build the zip on the phone first: the old backup is only replaced once a complete new one exists.
        val temp = File(context.cacheDir, "backup.zip.part")
        try {
            val written = temp.outputStream().buffered().use {
                LibraryBackup.write(
                    index, it,
                    load = { e -> ProjectBundle(SafBundleFiles(context, folderOf(folders.getValue(e.id)))).load().document },
                    open = { e, ref ->
                        val bundled = ref.bundledPath
                        when {
                            bundled != null -> fileIn(folderOf(folders.getValue(e.id)), bundled)
                                ?.let { f -> resolver.openInputStream(f.uri) }
                            ref.originalUri.startsWith("file:") || allMedia -> resolver.openInputStream(Uri.parse(ref.originalUri))
                            else -> null
                        }
                    },
                    onProgress = onProgress,
                    extras = brandExtras(),
                )
            }
            val out = resolver.openOutputStream(target, "wt")
                ?: throw FileNotFoundException("Can't write the backup file. Choose it again.")
            out.use { o -> temp.inputStream().use { it.copyTo(o) } }
            prefs.edit().putLong(KEY_LAST_BACKUP, started).apply()
            written
        } finally {
            temp.delete()
        }
    }

    data class Restored(val restored: Int, val alreadyHere: Int, val failed: Int)

    /**
     * Restores every project from [backup] that isn't already in the library (same id, folder still there) into
     * new `.itedit` folders inside [parentTreeUri], with their home-screen folder, template and trash state.
     */
    suspend fun restoreBackup(parentTreeUri: Uri, backup: Uri, onProgress: (Int) -> Unit): Restored =
        withContext(Dispatchers.IO) {
            setProjectsFolder(parentTreeUri)
            val parent = DocumentFile.fromTreeUri(context, parentTreeUri) ?: throw FileNotFoundException("$parentTreeUri")
            val present = db.recentProjects().all()
                .filter { runCatching { folderOf(Uri.parse(it.bundleUri)).exists() }.getOrDefault(false) }
                .mapTo(HashSet()) { it.projectId }
            val done = mutableListOf<Triple<LibraryBackup.Entry, Uri, ProjectDocument>>()
            var here = 0
            val input = context.contentResolver.openInputStream(backup) ?: throw FileNotFoundException("$backup")
            val index = input.use {
                LibraryBackup.read(it, { entry, unpack ->
                    if (entry.id in present) {
                        here++
                        return@read
                    }
                    val folderName = uniqueName(sanitize(entry.name)) { n -> parent.findFile(n + BundleLayout.EXTENSION) != null } +
                        BundleLayout.EXTENSION
                    val folder = parent.createDirectory(folderName) ?: throw FileNotFoundException("Cannot create $folderName")
                    try {
                        val media = folder.createDirectory(BundleLayout.MEDIA_DIR) ?: error("Cannot create media folder")
                        val doc = unpack(mediaSink(media))
                        ProjectBundle(SafBundleFiles(context, folder)).save(doc)
                        done += Triple(entry, folder.uri, doc)
                    } catch (e: Exception) {
                        folder.delete()
                    }
                }, onProgress, onExtra = ::restoreBrandExtra)
            }
            for ((entry, uri, doc) in done) {
                touchRecent(uri, doc, folder = entry.folder, isTemplate = entry.isTemplate)
                entry.trashedAtMs?.let { db.recentProjects().setTrashed(listOf(doc.id), it) }
            }
            Restored(done.size, here, failed = index.projects.size - done.size - here)
        }

    /** The brand kit (kit.json and logo PNGs in files/brand) travels with the backup; the credit video is too big. */
    private fun brandExtras(): Map<String, ByteArray> {
        val dir = File(context.filesDir, "brand")
        val files = listOf(File(dir, "kit.json")) + (File(dir, "logos").listFiles { f -> f.extension == "png" }?.toList() ?: emptyList())
        return files.filter { it.isFile }.associate { "brand/" + it.relativeTo(dir).path to it.readBytes() }
    }

    /** Restores a brand file only when this phone doesn't have it, so a restore never overwrites newer local choices. */
    private fun restoreBrandExtra(name: String, bytes: ByteArray) {
        if (name != "brand/kit.json" && !(name.startsWith("brand/logos/") && name.endsWith(".png"))) return
        val target = File(context.filesDir, name)
        if (target.exists()) return
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }

    private fun fileIn(root: DocumentFile, path: String): DocumentFile? {
        var dir = root
        val parts = path.split('/')
        for (part in parts.dropLast(1)) dir = dir.findFile(part)?.takeIf { it.isDirectory } ?: return null
        return dir.findFile(parts.last())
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
        private const val KEY_HOME_GRID = "home_grid"
        private const val KEY_HOME_SORT = "home_sort"
        private const val KEY_UPDATES_SEEN = "updates_seen"
        private const val KEY_BACKUP_FILE = "backup_file"
        private const val KEY_AUTO_BACKUP = "backup_auto"
        private const val KEY_BACKUP_ALL_MEDIA = "backup_all_media"
        private const val KEY_LAST_BACKUP = "backup_last_ms"
        private const val KEY_LAST_CHANGE = "library_changed_ms"
        internal fun sanitize(name: String): String =
            name.replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), "_").trim().ifEmpty { "Untitled" }.take(80)

        fun uniqueName(base: String, taken: (String) -> Boolean): String {
            if (!taken(base)) return base
            var n = 2
            while (taken("$base ($n)")) n++
            return "$base ($n)"
        }
    }
}
