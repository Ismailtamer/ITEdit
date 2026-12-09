package dev.itedit.core.media

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.MetadataRetriever
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import java.util.concurrent.TimeUnit

/** Why a file could not be imported, phrased for the user. */
class UnsupportedMediaException(message: String) : Exception(message)

/**
 * Reads duration, size, fps, rotation, HDR and audio format with framework APIs, and checks that the device
 * has a decoder for every track. Codecs without a decoder are reported clearly instead of failing later in
 * preview or export (FFmpeg fallback arrives in Phase 2).
 */
class MediaProber(private val context: Context) {

    fun probe(uri: Uri, id: String, kind: MediaKind, displayName: String, sizeBytes: Long): MediaRef = when (kind) {
        MediaKind.IMAGE -> probeImage(uri, id, displayName, sizeBytes)
        else -> probeAv(uri, id, kind, displayName, sizeBytes)
    }

    private fun probeImage(uri: Uri, id: String, name: String, size: Long): MediaRef {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) throw UnsupportedMediaException("$name is not a readable image")
        return MediaRef(id, MediaKind.IMAGE, name, uri.toString(), sizeBytes = size, width = opts.outWidth, height = opts.outHeight)
    }

    private fun probeAv(uri: Uri, id: String, kind: MediaKind, name: String, size: Long): MediaRef {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            retriever.setDataSource(context, uri)
            extractor.setDataSource(context, uri, null)
            val durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1_000
            var frameRateMilli = 0
            var sampleRate = 0
            var hasVideo = false
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    hasVideo = true
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        frameRateMilli = (frameRateOf(format) * 1_000).toInt()
                    }
                }
                if (mime.startsWith("audio/") && format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if ((mime.startsWith("video/") || mime.startsWith("audio/")) && !hasDecoder(format)) {
                    throw UnsupportedMediaException("$name uses $mime, which this phone cannot decode yet")
                }
            }
            if (kind == MediaKind.VIDEO && !hasVideo) throw UnsupportedMediaException("$name has no video track")
            if (durationUs <= 0) throw UnsupportedMediaException("$name has no duration")
            val transfer = if (Build.VERSION.SDK_INT >= 30) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
            } else {
                null
            }
            return MediaRef(
                id = id,
                kind = kind,
                displayName = name,
                originalUri = uri.toString(),
                sizeBytes = size,
                durationUs = durationUs,
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                frameRateMilli = frameRateMilli,
                audioSampleRate = sampleRate,
                isHdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG,
                rotationDegrees = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
            )
        } catch (e: UnsupportedMediaException) {
            throw e
        } catch (e: Exception) {
            // The framework extractor misses some containers Media3 plays (AVI, FLV, MPEG-PS, ...).
            return probeWithMedia3(uri, id, kind, name, size)
                ?: throw UnsupportedMediaException("$name could not be read (${e.javaClass.simpleName})")
        } finally {
            retriever.release()
            extractor.release()
        }
    }

    /** Fallback probe through Media3's own extractors. Returns null when Media3 cannot read the file either. */
    @OptIn(UnstableApi::class)
    private fun probeWithMedia3(uri: Uri, id: String, kind: MediaKind, name: String, size: Long): MediaRef? {
        val retriever = runCatching { MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build() }.getOrNull()
            ?: return null
        return retriever.use { r ->
            val groups = runCatching { r.retrieveTrackGroups().get(PROBE_TIMEOUT_S, TimeUnit.SECONDS) }.getOrNull()
                ?: return null
            val durationUs = runCatching { r.retrieveDurationUs().get(PROBE_TIMEOUT_S, TimeUnit.SECONDS) }.getOrNull()
                ?.takeIf { it != C.TIME_UNSET } ?: 0L
            val formats = (0 until groups.length).flatMap { g -> (0 until groups[g].length).map { groups[g].getFormat(it) } }
            val video = formats.firstOrNull { MimeTypes.isVideo(it.sampleMimeType) }
            val audio = formats.firstOrNull { MimeTypes.isAudio(it.sampleMimeType) }
            for (f in listOfNotNull(video, audio)) {
                val mime = f.sampleMimeType ?: continue
                val probe = if (MimeTypes.isVideo(mime)) {
                    MediaFormat.createVideoFormat(mime, f.width.coerceAtLeast(16), f.height.coerceAtLeast(16))
                } else {
                    MediaFormat.createAudioFormat(mime, f.sampleRate.coerceAtLeast(8_000), f.channelCount.coerceAtLeast(1))
                }
                if (codecs.findDecoderForFormat(probe) == null) {
                    throw UnsupportedMediaException("$name uses $mime, which this phone cannot decode yet")
                }
            }
            if (kind == MediaKind.VIDEO && video == null) throw UnsupportedMediaException("$name has no video track")
            if (durationUs <= 0) throw UnsupportedMediaException("$name has no duration")
            val transfer = video?.colorInfo?.colorTransfer
            MediaRef(
                id = id,
                kind = kind,
                displayName = name,
                originalUri = uri.toString(),
                sizeBytes = size,
                durationUs = durationUs,
                width = video?.width?.coerceAtLeast(0) ?: 0,
                height = video?.height?.coerceAtLeast(0) ?: 0,
                frameRateMilli = video?.frameRate?.takeIf { it > 0 }?.let { (it * 1_000).toInt() } ?: 0,
                audioSampleRate = audio?.sampleRate?.coerceAtLeast(0) ?: 0,
                isHdr = transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG,
                rotationDegrees = video?.rotationDegrees ?: 0,
            )
        }
    }

    private fun frameRateOf(format: MediaFormat): Float =
        runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
            .getOrElse { format.getFloat(MediaFormat.KEY_FRAME_RATE) }

    private fun hasDecoder(format: MediaFormat): Boolean {
        // findDecoderForFormat rejects formats that carry a frame rate key on some API levels.
        val copy = MediaFormat(format).apply { removeKey(MediaFormat.KEY_FRAME_RATE) }
        return codecs.findDecoderForFormat(copy) != null
    }

    private val codecs by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }

    private companion object {
        const val PROBE_TIMEOUT_S = 10L
    }
}
