package dev.itedit.core.project

import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable project archive (P2-16): one `.itedit.zip` holding `project.json` and every readable media file under
 * `media/`, so a project moves between phones, SD cards, SSDs or cloud drives as a single file. Media is stored
 * without recompression (video is already compressed). Pure JVM: callers supply the streams.
 */
object ProjectArchive {

    const val EXTENSION = ".itedit.zip"
    private const val JSON = "project.json"
    private const val MEDIA = "media/"
    private const val MAX_JSON_BYTES = 32L * 1024 * 1024
    private const val MAX_NAME = 200

    data class Written(val packed: Int, val skipped: Int)

    /**
     * Writes [doc] to [out]. [open] gives a stream for a media item, or null when it can't be read (those keep
     * their original URI and will show as missing if that is gone). [onProgress] gets (done, total) media items.
     */
    fun write(
        doc: ProjectDocument,
        out: OutputStream,
        open: (MediaRef) -> InputStream?,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Written {
        var skipped = 0
        val names = HashSet<String>()
        ZipOutputStream(out).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            val media = doc.media.mapIndexed { i, ref ->
                onProgress(i, doc.media.size)
                val input = runCatching { open(ref) }.getOrNull()
                if (input == null) {
                    skipped++
                    // Its old bundle path means nothing in the new bundle; relink finds it by original URI.
                    ref.copy(bundledPath = null)
                } else {
                    val name = unique(safeName(Relink.collectedName(ref)), names)
                    input.use {
                        zip.putNextEntry(ZipEntry(MEDIA + name))
                        it.copyTo(zip)
                        zip.closeEntry()
                    }
                    ref.copy(bundledPath = MEDIA + name)
                }
            }
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            zip.putNextEntry(ZipEntry(JSON))
            zip.write(ProjectCodec.encode(doc.copy(media = media)).toByteArray())
            zip.closeEntry()
            onProgress(doc.media.size, doc.media.size)
        }
        return Written(doc.media.size - skipped, skipped)
    }

    /**
     * Reads an archive. Each media entry goes to [sink], which returns the stream to write and the file name it
     * really used (some storage providers rename). Entries other than `project.json` and plain `media/<name>`
     * files are ignored, so a crafted archive can't write outside the project. The document gets [newId] so
     * importing twice never clashes with the original. Throws [IllegalArgumentException] for a non-archive.
     */
    fun read(input: InputStream, newId: String, sink: (String) -> Pair<OutputStream, String>): ProjectDocument {
        var json: String? = null
        val renamed = HashMap<String, String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                when {
                    entry.isDirectory -> Unit
                    name == JSON -> json = readCapped(zip)
                    name.startsWith(MEDIA) -> {
                        val file = name.removePrefix(MEDIA)
                        if (isSafe(file)) {
                            val (stream, actual) = sink(file)
                            stream.use { zip.copyTo(it) }
                            renamed[MEDIA + file] = MEDIA + actual
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        val text = json ?: throw IllegalArgumentException("This file isn't an ITEdit project archive")
        val doc = try {
            ProjectCodec.decode(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("The project inside this archive is damaged", e)
        }
        return doc.copy(
            id = newId,
            media = doc.media.map { m -> m.bundledPath?.let { renamed[it] }?.let { m.copy(bundledPath = it) } ?: m },
        )
    }

    /** A plain file name: no folders, no `..`, not hidden, reasonable length. */
    fun isSafe(name: String): Boolean =
        name.isNotBlank() && name.length <= MAX_NAME && '/' !in name && '\\' !in name && !name.startsWith(".") &&
            name.none { it.code < 32 }

    private fun safeName(name: String): String =
        name.map { if (it == '/' || it == '\\' || it.code < 32) '_' else it }.joinToString("").trimStart('.').take(MAX_NAME)
            .ifBlank { "media" }

    private fun unique(name: String, taken: MutableSet<String>): String {
        var candidate = name
        var n = 2
        while (!taken.add(candidate)) candidate = "${n++}-$name"
        return candidate
    }

    private fun readCapped(input: InputStream): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            require(total <= MAX_JSON_BYTES) { "project.json in this archive is too large" }
            bytes.write(buf, 0, n)
        }
        return bytes.toString(Charsets.UTF_8)
    }
}
