package dev.itedit.core.storage

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import dev.itedit.core.project.BundleFiles
import java.io.FileNotFoundException

/**
 * [BundleFiles] over a Storage Access Framework directory (the `.itedit` folder the user picked or we created).
 * Supports one level of sub-folders (e.g. `media/clip.mp4`), which is all the bundle layout uses.
 */
class SafBundleFiles(private val context: Context, private val root: DocumentFile) : BundleFiles {

    override fun exists(path: String): Boolean = find(path) != null

    override fun readText(path: String): String {
        val doc = find(path) ?: throw FileNotFoundException(path)
        val stream = context.contentResolver.openInputStream(doc.uri) ?: throw FileNotFoundException(path)
        return stream.bufferedReader().use { it.readText() }
    }

    override fun writeText(path: String, text: String) {
        val doc = find(path) ?: create(path)
        // "wt" truncates: without it a shorter write leaves stale bytes at the end of the file.
        val stream = context.contentResolver.openOutputStream(doc.uri, "wt") ?: throw FileNotFoundException(path)
        stream.bufferedWriter().use { it.write(text) }
    }

    override fun rename(from: String, to: String) {
        val source = find(from) ?: throw FileNotFoundException(from)
        require(parentOf(from) == parentOf(to)) { "SAF rename must stay in the same folder: $from -> $to" }
        // Move any existing target aside first, so a provider that refuses the rename cannot lose it.
        val existing = find(to)
        val aside = nameOf(to) + ".old"
        if (existing != null) {
            find(parentOf(to).let { if (it.isEmpty()) aside else "$it/$aside" })?.delete()
            if (!existing.renameTo(aside)) throw FileNotFoundException("Rename failed: $to -> $aside")
        }
        if (!source.renameTo(nameOf(to))) {
            existing?.renameTo(nameOf(to))
            throw FileNotFoundException("Rename failed: $from -> $to")
        }
        existing?.delete()
    }

    override fun delete(path: String) {
        find(path)?.delete()
    }

    private fun find(path: String): DocumentFile? {
        var dir: DocumentFile = root
        val parts = path.split('/')
        for (part in parts.dropLast(1)) dir = dir.findFile(part)?.takeIf { it.isDirectory } ?: return null
        return dir.findFile(parts.last())
    }

    private fun create(path: String): DocumentFile {
        var dir: DocumentFile = root
        val parts = path.split('/')
        for (part in parts.dropLast(1)) {
            dir = dir.findFile(part) ?: dir.createDirectory(part) ?: throw FileNotFoundException("mkdir $part")
        }
        // application/octet-stream keeps SAF providers from appending an extension to our names.
        return dir.createFile("application/octet-stream", parts.last()) ?: throw FileNotFoundException(path)
    }

    private fun parentOf(path: String) = path.substringBeforeLast('/', "")
    private fun nameOf(path: String) = path.substringAfterLast('/')
}
