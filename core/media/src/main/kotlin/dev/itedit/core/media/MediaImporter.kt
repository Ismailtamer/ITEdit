package dev.itedit.core.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import dev.itedit.core.project.ImportType
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.MediaTypes
import dev.itedit.core.subtitle.SrtCodec
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.subtitle.VttCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Turns URIs returned by the Photo Picker (`PickMultipleVisualMedia`) or `OpenMultipleDocuments` into probed
 * [MediaRef]s, parsed subtitles and font URIs. Placement on the timeline is done by `ImportPlanner`.
 */
class MediaImporter(private val context: Context, private val prober: MediaProber = MediaProber(context)) {

    data class Batch(
        val media: List<MediaRef>,
        val subtitles: List<Pair<String, List<SubtitleCue>>>,
        val fonts: List<Uri>,
        /** One user-readable line per file that could not be imported. */
        val errors: List<String>,
    )

    suspend fun import(uris: List<Uri>): Batch = withContext(Dispatchers.IO) {
        val media = mutableListOf<MediaRef>()
        val subtitles = mutableListOf<Pair<String, List<SubtitleCue>>>()
        val fonts = mutableListOf<Uri>()
        val errors = mutableListOf<String>()
        for (uri in uris) {
            var name = uri.lastPathSegment ?: "file"
            try {
                val (displayName, size) = nameAndSize(uri)
                name = displayName
                persist(uri)
                when (MediaTypes.classify(context.contentResolver.getType(uri), name)) {
                    ImportType.VIDEO -> media += prober.probe(uri, newId(), MediaKind.VIDEO, name, size)
                    ImportType.AUDIO -> media += prober.probe(uri, newId(), MediaKind.AUDIO, name, size)
                    ImportType.IMAGE -> media += prober.probe(uri, newId(), MediaKind.IMAGE, name, size)
                    ImportType.SUBTITLE -> subtitles += name to parseSubtitles(uri, name)
                    ImportType.FONT -> fonts += uri
                    ImportType.UNSUPPORTED -> errors += "$name is not a supported file type"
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
        Batch(media, subtitles, fonts, errors)
    }

    private fun parseSubtitles(uri: Uri, name: String): List<SubtitleCue> {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        return if (name.endsWith(".vtt", ignoreCase = true)) VttCodec.parse(text) else SrtCodec.parse(text)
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

    /** Keep read access across restarts (works for SAF and Photo Picker URIs). Failure is non-fatal. */
    private fun persist(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun newId() = UUID.randomUUID().toString()

    companion object {
        /** MIME filter for `OpenMultipleDocuments` (audio, subtitles, fonts; video/images also allowed). */
        val DOCUMENT_MIME_TYPES = arrayOf(
            "audio/*", "video/*", "image/*", "application/x-subrip", "text/vtt", "text/plain",
            "font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream",
        )
    }
}
