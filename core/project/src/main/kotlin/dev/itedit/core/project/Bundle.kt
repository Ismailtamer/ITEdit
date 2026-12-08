package dev.itedit.core.project

/**
 * Minimal file access a `.itedit` bundle needs. The Android implementation wraps SAF `DocumentFile`;
 * tests use [InMemoryBundleFiles]. Paths are relative to the bundle root and use '/'.
 */
interface BundleFiles {
    fun exists(path: String): Boolean
    fun readText(path: String): String
    fun writeText(path: String, text: String)
    /** Replace [to] with [from]. Must not leave [to] missing if the process dies midway on a sane FS. */
    fun rename(from: String, to: String)
    fun delete(path: String)
}

object BundleLayout {
    const val PROJECT_JSON = "project.json"
    const val PROJECT_TMP = "project.json.tmp"
    const val PROJECT_BAK = "project.json.bak"
    const val MEDIA_DIR = "media"
    const val PROXY_DIR = "proxies"
    const val EXTENSION = ".itedit"
}

/** Crash-safe save/load of a bundle's project.json. */
class ProjectBundle(private val files: BundleFiles) {

    /** Write tmp, keep the previous file as .bak, then move tmp into place. */
    fun save(doc: ProjectDocument) {
        val text = ProjectCodec.encode(doc)
        files.writeText(BundleLayout.PROJECT_TMP, text)
        // Verify what we wrote decodes before touching the real file.
        ProjectCodec.decode(files.readText(BundleLayout.PROJECT_TMP))
        if (files.exists(BundleLayout.PROJECT_JSON)) {
            if (files.exists(BundleLayout.PROJECT_BAK)) files.delete(BundleLayout.PROJECT_BAK)
            files.rename(BundleLayout.PROJECT_JSON, BundleLayout.PROJECT_BAK)
        }
        files.rename(BundleLayout.PROJECT_TMP, BundleLayout.PROJECT_JSON)
    }

    /** Load project.json, falling back to the .bak copy if the main file is missing or corrupt. */
    fun load(): LoadResult {
        val primary = runCatching { ProjectCodec.decode(files.readText(BundleLayout.PROJECT_JSON)) }
        primary.getOrNull()?.let { return LoadResult(it, recoveredFromBackup = false) }
        // A newer-app file must not be "recovered" from an older backup: the next save would destroy it.
        (primary.exceptionOrNull() as? NewerSchemaException)?.let { throw it }
        if (files.exists(BundleLayout.PROJECT_BAK)) {
            runCatching { ProjectCodec.decode(files.readText(BundleLayout.PROJECT_BAK)) }.getOrNull()
                ?.let { return LoadResult(it, recoveredFromBackup = true) }
        }
        throw primary.exceptionOrNull() as? ProjectFormatException
            ?: ProjectFormatException("Cannot open project", primary.exceptionOrNull())
    }

    data class LoadResult(val document: ProjectDocument, val recoveredFromBackup: Boolean)
}

class InMemoryBundleFiles(initial: Map<String, String> = emptyMap()) : BundleFiles {
    val files = initial.toMutableMap()
    override fun exists(path: String) = path in files
    override fun readText(path: String) = files[path] ?: throw NoSuchElementException(path)
    override fun writeText(path: String, text: String) { files[path] = text }
    override fun rename(from: String, to: String) { files[to] = files.remove(from) ?: throw NoSuchElementException(from) }
    override fun delete(path: String) { files.remove(path) }
}
