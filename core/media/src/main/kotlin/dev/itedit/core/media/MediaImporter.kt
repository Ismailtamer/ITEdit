package dev.itedit.core.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import dev.itedit.core.project.ImportType
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.MediaTypes
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.subtitle.SubtitleFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Turns URIs from the in-app gallery (MediaStore), the Photo Picker, other apps (Google Photos, Drive, ...) or
 * `OpenMultipleDocuments` into probed
 * [MediaRef]s, parsed subtitles and font URIs. Placement on the timeline is done by `ImportPlanner`.
 */
class MediaImporter(private val context: Context, private val prober: MediaProber = MediaProber(context)) {

    data class Batch(
        val media: List<MediaRef>,
        val subtitles: List<Pair<String, List<SubtitleCue>>>,
        val fonts: List<Uri>,
        /** One user-readable line per file that could not be imported. */
        val errors: List<String>,
        /** Media whose read access ends when the app closes (some other apps' links); copy these into the project. */
        val temporary: Set<String> = emptySet(),
    )

    /** [onProgress] gets the number of files done so far, before each file and once at the end. */
    suspend fun import(uris: List<Uri>, onProgress: (done: Int) -> Unit = {}): Batch = withContext(Dispatchers.IO) {
        val media = mutableListOf<MediaRef>()
        val subtitles = mutableListOf<Pair<String, List<SubtitleCue>>>()
        val fonts = mutableListOf<Uri>()
        val errors = mutableListOf<String>()
        val temporary = mutableSetOf<String>()
        for ((i, uri) in uris.withIndex()) {
            onProgress(i)
            var name = uri.lastPathSegment ?: "file"
            try {
                val (displayName, size) = nameAndSize(uri)
                name = displayName
                val persisted = persist(uri)
                val kind = when (MediaTypes.classify(context.contentResolver.getType(uri), name)) {
                    ImportType.VIDEO -> MediaKind.VIDEO
                    ImportType.AUDIO -> MediaKind.AUDIO
                    ImportType.IMAGE -> MediaKind.IMAGE
                    ImportType.SUBTITLE -> { subtitles += name to parseSubtitles(uri, name); null }
                    ImportType.FONT -> { fonts += uri; null }
                    ImportType.UNSUPPORTED -> { errors += "$name is not a supported file type"; null }
                }
                if (kind != null) {
                    val ref = prober.probe(uri, newId(), kind, name, size)
                    media += ref
                    if (!persisted && !gallery.keepsAccess(uri, kind)) temporary += ref.id
                }
            } catch (e: UnsupportedMediaException) {
                errors += e.message ?: name
            } catch (e: IllegalArgumentException) {
                errors += "$name: ${e.message}"
            } catch (e: SecurityException) {
                errors += "$name: access was revoked, pick it again"
            } catch (e: java.io.IOException) {
                errors += "$name could not be read"
            }
        }
        onProgress(uris.size)
        Batch(media, subtitles, fonts, errors, temporary)
    }

    private fun parseSubtitles(uri: Uri, name: String): List<SubtitleCue> {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        return SubtitleFormats.parse(name, text)
    }

    private fun nameAndSize(uri: Uri): Pair<String, Long> {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0) ?: uri.lastPathSegment.orEmpty()
                    val size = if (c.isNull(1)) -1L else c.getLong(1)
                    return name to size
                }
            }
        return (uri.lastPathSegment ?: "file") to -1L
    }

    /** Keeps read access across restarts (works for SAF and Photo Picker URIs). False when it is not possible. */
    private fun persist(uri: Uri): Boolean = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    private val gallery by lazy { MediaStoreGallery(context) }

    private fun newId() = UUID.randomUUID().toString()

    companion object {
        /** MIME filter for `OpenMultipleDocuments` (audio, subtitles, fonts; video/images also allowed). */
        val DOCUMENT_MIME_TYPES = arrayOf(
            "audio/*", "video/*", "image/*", "text/plain", "font/ttf", "font/otf", "application/x-font-ttf",
            "application/octet-stream",
        ) + MediaTypes.SUBTITLE_MIME_TYPES
    }
}
