package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whole-library backup: one zip, usually kept in Google Drive, holding `library.json` (home-screen folders,
 * templates, trash) and one [ProjectArchive] per project under `projects/<id>.itedit.zip`. Projects keep their
 * ids, so restoring twice never duplicates. Pure JVM: callers supply the streams.
 */
object LibraryBackup {

    const val FILE_NAME = "ITEdit backup.zip"
    private const val INDEX = "library.json"
    private const val PROJECTS = "projects/"
    private const val PREFS = "prefs/"
    private const val MAX_EXTRA_BYTES = 8L * 1024 * 1024
    private const val MAX_INDEX_BYTES = 8L * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Entry(
        val id: String,
        val name: String,
        val folder: String = "",
        val isTemplate: Boolean = false,
        val trashedAtMs: Long? = null,
    )

    @Serializable
    data class Index(val version: Int = 1, val createdAtMs: Long, val projects: List<Entry>)

    data class Written(val projects: Int, val skippedProjects: Int, val media: Int)

    /**
     * Writes the index first, then each project. [load] returns null for a project that can't be read (it is
     * left out). [open] returns a stream for a media item to include, or null to keep it as a reference only.
     * [onProgress] gets a percentage.
     */
    fun write(
        index: Index,
        out: OutputStream,
        load: (Entry) -> ProjectDocument?,
        open: (Entry, MediaRef) -> InputStream?,
        onProgress: (Int) -> Unit = {},
        extras: Map<String, ByteArray> = emptyMap(),
    ): Written {
        var written = 0
        var media = 0
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(INDEX))
            zip.write(json.encodeToString(Index.serializer(), index).toByteArray())
            zip.closeEntry()
            // Preferences such as the brand kit (small files, `/`-separated names), stored as prefs/<name>.
            for ((name, bytes) in extras) {
                if (!isSafeExtra(name) || bytes.size > MAX_EXTRA_BYTES) continue
                zip.putNextEntry(ZipEntry(PREFS + name))
                zip.write(bytes)
                zip.closeEntry()
            }
            index.projects.forEachIndexed { i, entry ->
                onProgress(i * 100 / index.projects.size.coerceAtLeast(1))
                val doc = runCatching { load(entry) }.getOrNull()
                if (doc == null || !ProjectArchive.isSafe(entry.id)) return@forEachIndexed
                zip.putNextEntry(ZipEntry(PROJECTS + entry.id + ProjectArchive.EXTENSION))
                val result = ProjectArchive.write(doc, KeepOpenOut(zip), { open(entry, it) }) { done, total ->
                    if (total > 0) onProgress((i * 100 + done * 100 / total) / index.projects.size)
                }
                zip.closeEntry()
                written++
                media += result.packed
            }
        }
        onProgress(100)
        return Written(written, index.projects.size - written, media)
    }

    /**
     * Reads a backup. For each project found, [restore] gets its index entry and an `unpack` function to call
     * with a media sink (as in [ProjectArchive.read]); `unpack` returns the document with its original id.
     * Throws [IllegalArgumentException] for a file that isn't an ITEdit backup.
     */
    fun read(
        input: InputStream,
        restore: (Entry, unpack: ((String) -> Pair<OutputStream, String>) -> ProjectDocument) -> Unit,
        onProgress: (Int) -> Unit = {},
        onExtra: (name: String, bytes: ByteArray) -> Unit = { _, _ -> },
    ): Index {
        var index: Index? = null
        var done = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                when {
                    entry.isDirectory -> Unit
                    name == INDEX && index == null -> index = decodeIndex(zip)
                    name.startsWith(PREFS) && isSafeExtra(name.removePrefix(PREFS)) -> {
                        val bytes = zip.readNBytes((MAX_EXTRA_BYTES + 1).toInt())
                        if (bytes.size <= MAX_EXTRA_BYTES) onExtra(name.removePrefix(PREFS), bytes)
                    }
                    name.startsWith(PROJECTS) && name.endsWith(ProjectArchive.EXTENSION) -> {
                        val known = index ?: throw IllegalArgumentException("This backup is damaged (no project list)")
                        val id = name.removePrefix(PROJECTS).removeSuffix(ProjectArchive.EXTENSION)
                        val meta = known.projects.firstOrNull { it.id == id }
                        if (meta != null && ProjectArchive.isSafe(id)) {
                            restore(meta) { sink -> ProjectArchive.read(KeepOpenIn(zip), id, sink) }
                            onProgress(++done * 100 / known.projects.size.coerceAtLeast(1))
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        return index ?: throw IllegalArgumentException("This file isn't an ITEdit backup")
    }

    private fun isSafeExtra(name: String): Boolean = name.split('/').let { parts -> parts.size <= 4 && parts.all(ProjectArchive::isSafe) }

    private fun decodeIndex(input: InputStream): Index {
        val bytes = input.readNBytes((MAX_INDEX_BYTES + 1).toInt())
        require(bytes.size <= MAX_INDEX_BYTES) { "library.json in this backup is too large" }
        return try {
            json.decodeFromString(Index.serializer(), bytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw IllegalArgumentException("This backup is damaged", e)
        }
    }

    /** Lets a nested archive close its own zip without closing the outer one. */
    private class KeepOpenOut(out: OutputStream) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() = out.flush()
    }

    private class KeepOpenIn(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }
}
