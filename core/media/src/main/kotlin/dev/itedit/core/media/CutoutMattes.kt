package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

/**
 * The subject mattes behind [dev.itedit.core.timeline.Cutout] (N-09): [count] probability maps of [SelfieSegmenter.SIDE]
 * squared (8 bit), one every [stepUs] of source time from [startUs]. A photo has one. Kept in app storage; renderer and
 * editor read the same file, so preview and export agree. Not part of project archives: without the file the clip
 * plays unchanged.
 */
class Matte(val startUs: Long, val stepUs: Long, val count: Int, val data: ByteArray) {
    val side get() = SelfieSegmenter.SIDE
}

object CutoutMattes {
    private fun file(context: Context, id: String) =
        File(context.filesDir, "cutout/" + id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".matte")

    fun load(context: Context, id: String): Matte? = runCatching {
        DataInputStream(file(context, id).inputStream().buffered()).use { input ->
            val count = input.readInt()
            val start = input.readLong()
            val step = input.readLong()
            val data = ByteArray(count * SIZE * SIZE).also { input.readFully(it) }
            Matte(start, step, count, data)
        }
    }.getOrNull()

    private fun save(context: Context, id: String, m: Matte) {
        val f = file(context, id).also { it.parentFile?.mkdirs() }
        DataOutputStream(f.outputStream().buffered()).use { out ->
            out.writeInt(m.count)
            out.writeLong(m.startUs)
            out.writeLong(m.stepUs)
            out.write(m.data)
        }
    }

    /**
     * Segments [media] over the source range [fromUs, toUs) (a photo: once) and stores the mattes under a new id,
     * which is returned. [progress] gets 0..100. Slow: call off the main thread.
     */
    fun build(
        context: Context, media: MediaRef, uri: Uri, fromUs: Long, toUs: Long,
        open: () -> SelfieSegmenter = { SelfieSegmenter.open(context) },
        progress: (Int) -> Unit = {},
    ): String {
        val image = media.kind == MediaKind.IMAGE
        val step = if (image) 1_000_000L else CutoutMath.stepUs(toUs - fromUs)
        val count = if (image) 1 else CutoutMath.sampleCount(toUs - fromUs, step)
        val data = ByteArray(count * SIZE * SIZE)
        val retriever = if (image) null else MediaMetadataRetriever().apply { setDataSource(context, uri) }
        try {
            open().use { seg ->
                for (i in 0 until count) {
                    val us = minOf(fromUs + i * step, maxOf(fromUs, toUs - 1))
                    val frame: Bitmap = (if (image) FrameGrabber.still(context, media, uri, 0, SIZE)
                    else retriever!!.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, SIZE, SIZE))
                        ?: throw IllegalStateException("Could not read the picture")
                    val p = seg.segment(frame)
                    frame.recycle()
                    for (j in p.indices) data[i * SIZE * SIZE + j] = (p[j] * 255f + 0.5f).toInt().toByte()
                    progress((i + 1) * 100 / count)
                }
            }
        } finally {
            retriever?.release()
        }
        val id = UUID.randomUUID().toString()
        save(context, id, Matte(fromUs, step, count, data))
        return id
    }

    private const val SIZE = SelfieSegmenter.SIDE
}
