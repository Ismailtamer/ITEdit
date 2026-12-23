package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.SceneChanges
import dev.itedit.core.project.SceneChanges.FrameSig

/** Samples a video into tiny luma thumbnails for [SceneChanges.analyze] (N-41). Offline; call off the main thread. */
object SceneScanner {
    const val SAMPLES_PER_SECOND = 5
    const val MAX_SAMPLES = 3000 // 10 min at 5/s; longer clips are sampled more sparsely

    /** Source-time samples of [uri] between [fromUs] and [toUs]; [onProgress] gets 0..1. Frames that can't be read are skipped. */
    fun scan(context: Context, uri: Uri, fromUs: Long, toUs: Long, onProgress: (Float) -> Unit = {}): List<FrameSig> {
        val span = (toUs - fromUs).coerceAtLeast(1)
        val step = maxOf(1_000_000L / SAMPLES_PER_SECOND, span / MAX_SAMPLES)
        val mmr = MediaMetadataRetriever()
        val out = ArrayList<FrameSig>()
        try {
            mmr.setDataSource(context, uri)
            var t = fromUs
            while (t < toUs) {
                val bmp = mmr.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, SceneChanges.W, SceneChanges.H)
                if (bmp != null) {
                    out += FrameSig(t, luma(bmp))
                    bmp.recycle()
                }
                onProgress(((t - fromUs).toFloat() / span).coerceIn(0f, 1f))
                t += step
            }
        } finally {
            mmr.release()
        }
        return out
    }

    private fun luma(src: Bitmap): ByteArray {
        val b = if (src.width == SceneChanges.W && src.height == SceneChanges.H) src else Bitmap.createScaledBitmap(src, SceneChanges.W, SceneChanges.H, true)
        val px = IntArray(SceneChanges.W * SceneChanges.H)
        b.getPixels(px, 0, SceneChanges.W, 0, 0, SceneChanges.W, SceneChanges.H)
        if (b !== src) b.recycle()
        return ByteArray(px.size) { i ->
            val c = px[i]
            ((((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8).toByte()
        }
    }
}
