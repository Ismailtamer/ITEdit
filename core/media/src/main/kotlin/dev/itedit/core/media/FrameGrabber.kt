package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import java.io.File
import java.util.UUID

/** Freeze frame (P2-18): saves the exact source frame as a PNG still the timeline can use like any photo. */
object FrameGrabber {
    /** Grabs the frame of [source] at [sourceUs] into app storage `files/freeze`. Call off the main thread. */
    fun freeze(context: Context, source: Uri, sourceUs: Long, name: String): MediaRef {
        val bitmap = MediaMetadataRetriever().run {
            try {
                setDataSource(context, source)
                getFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST)
            } finally {
                release()
            }
        } ?: throw IllegalStateException("Couldn't read that frame")
        val dir = File(context.filesDir, "freeze").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val file = File(dir, "$id.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return MediaRef(
            id = id,
            kind = MediaKind.IMAGE,
            displayName = "Freeze · $name",
            originalUri = Uri.fromFile(file).toString(),
            sizeBytes = file.length(),
            width = bitmap.width,
            height = bitmap.height,
        ).also { bitmap.recycle() }
    }

    /**
     * A display-sized still of [media] at [sourceUs] (upright, longest side about [maxSide] px) for editors such
     * as the crop box. [uri] must be playable. Null when it can't be read. Call off the main thread.
     */
    fun still(context: Context, media: MediaRef, uri: Uri, sourceUs: Long, maxSide: Int): Bitmap? = runCatching {
        if (media.kind == MediaKind.IMAGE) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize((longest / maxSide).coerceAtLeast(1))
                // Software pixels so callers can read them (scopes).
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            MediaMetadataRetriever().run {
                try {
                    setDataSource(context, uri)
                    getScaledFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST, maxSide, maxSide)
                } finally {
                    release()
                }
            }
        }
    }.getOrNull()
}
