package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.DepthLayers
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.ObjectSelect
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
class Matte(
    val startUs: Long, val stepUs: Long, val count: Int, val data: ByteArray,
    /** Brightness of the picture under each matte pixel (same layout), kept for text that follows the object's light and shade. */
    val luma: ByteArray? = null,
    /** Nearness from the depth model for a photo (one plane, 255 = near); only when the model was installed. */
    val depth: ByteArray? = null,
) {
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
            Matte(start, step, count, data, plane(context, id, "luma", count * SIZE * SIZE), plane(context, id, "depth", SIZE * SIZE))
        }
    }.getOrNull()

    private fun plane(context: Context, id: String, ext: String, size: Int): ByteArray? = runCatching {
        File(file(context, id).path.removeSuffix(".matte") + "." + ext).readBytes().takeIf { it.size == size }
    }.getOrNull()

    /** Removes a matte that ended up unused. */
    fun delete(context: Context, id: String) {
        file(context, id).delete()
        for (ext in listOf("luma", "depth")) File(file(context, id).path.removeSuffix(".matte") + "." + ext).delete()
    }

    private fun save(context: Context, id: String, m: Matte) {
        val f = file(context, id).also { it.parentFile?.mkdirs() }
        DataOutputStream(f.outputStream().buffered()).use { out ->
            out.writeInt(m.count)
            out.writeLong(m.startUs)
            out.writeLong(m.stepUs)
            out.write(m.data)
        }
        for ((ext, bytes) in listOf("luma" to m.luma, "depth" to m.depth)) {
            if (bytes != null) File(f.path.removeSuffix(".matte") + "." + ext).writeBytes(bytes)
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

    /**
     * Smart cutout: the object named by [prompt] on the picture at source time [pickUs] (box, line around it or tap, 0..1 of the
     * frame) is found by [ObjectSelect] and followed through the rest of [fromUs, toUs), both ways from [pickUs].
     * Stored like [build]; returns the new id. Slow: call off the main thread.
     */
    fun buildPicked(
        context: Context, media: MediaRef, uri: Uri, fromUs: Long, toUs: Long, pickUs: Long, prompt: ObjectSelect.Prompt,
        sensitivity: Float = 0.5f, open: () -> SelfieSegmenter = { SelfieSegmenter.open(context) }, edgeTam: Boolean = false, progress: (Int) -> Unit = {},
    ): String {
        val image = media.kind == MediaKind.IMAGE
        val step = if (image) 1_000_000L else CutoutMath.stepUs(toUs - fromUs)
        val count = if (image) 1 else CutoutMath.sampleCount(toUs - fromUs, step)
        val at = if (image) 0 else ((pickUs - fromUs + step / 2) / step).toInt().coerceIn(0, count - 1)
        val retriever = if (image) null else MediaMetadataRetriever().apply { setDataSource(context, uri) }
        val data = ByteArray(count * SIZE * SIZE)
        val luma = ByteArray(count * SIZE * SIZE)
        fun store(i: Int, p: FloatArray) {
            for (j in p.indices) data[i * SIZE * SIZE + j] = (p[j] * 255f + 0.5f).toInt().toByte()
        }
        try {
            fun rgb(i: Int): IntArray {
                val us = minOf(fromUs + i * step, maxOf(fromUs, toUs - 1))
                val frame = (if (image) FrameGrabber.still(context, media, uri, 0, SIZE)
                else retriever!!.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, SIZE, SIZE))
                    ?: throw IllegalStateException("Could not read the picture")
                val px = pixels(frame)
                for (j in px.indices) {
                    val c = px[j]
                    luma[i * SIZE * SIZE + j] = (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte()
                }
                return px
            }
            fun followByColour() {
            val firstPixels = rgb(at)
            var first = ObjectSelect.pick(firstPixels, SIZE, prompt, sensitivity)
            // Colour alone loses faces and hair on old grey photos: merge in the person segmenter's shape where it agrees.
            runCatching {
                val person = open().use { it.segment(Bitmap.createBitmap(IntArray(firstPixels.size) { firstPixels[it] or 0xFF000000.toInt() }, SIZE, SIZE, Bitmap.Config.ARGB_8888)) }
                first = ObjectSelect.withPeople(first, person, SIZE, prompt)
            }
            if (first.none { it > 0.5f }) throw IllegalStateException("Nothing found there. Draw the line tighter around it, or raise the sensitivity.")
            store(at, first)
            var done = 1
            progress(done * 100 / count)
            // Only the previous mask is needed. If the object is lost (hidden, or too fast), the last good mask is kept
            // so it can be found again, instead of every later frame going empty.
            var prev = first
            for (i in at + 1 until count) {
                val m = ObjectSelect.follow(rgb(i), SIZE, prev)
                prev = if (m.any { it > 0.5f }) m else prev
                store(i, prev)
                progress(++done * 100 / count)
            }
            prev = first
            for (i in at - 1 downTo 0) {
                val m = ObjectSelect.follow(rgb(i), SIZE, prev)
                prev = if (m.any { it > 0.5f }) m else prev
                store(i, prev)
                progress(++done * 100 / count)
            }
            }
            // Only when asked for (edgeTam) and the optional model is on the phone: EdgeTAM finds and follows the object. Otherwise colour does, as before.
            val tam = if (edgeTam && EdgeTam.installed(context)) runCatching { EdgeTam.open(context) }.getOrNull() else null
            if (tam == null) followByColour() else tam.use {
                followWithTam(it, prompt, at, count, progress, store = ::store, luma = luma) { i ->
                    val us = minOf(fromUs + i * step, maxOf(fromUs, toUs - 1))
                    (if (image) FrameGrabber.still(context, media, uri, 0, EdgeTam.SIDE)
                    else retriever!!.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, EdgeTam.SIDE, EdgeTam.SIDE))
                        ?: throw IllegalStateException("Could not read the picture")
                }
            }
        } finally {
            retriever?.release()
        }
        // A photo also gets its depth when the depth model is on the phone; the text then follows it, not only the shading.
        val depth = if (image && DepthEstimator.installed(context)) runCatching {
            val photo = FrameGrabber.still(context, media, uri, 0, 896) ?: error("no photo")
            val raw = DepthEstimator.open(context).use { it.estimate(photo) }
            photo.recycle()
            val near = DepthLayers.resample(DepthLayers.nearness(raw.values, raw.width, raw.height, false), raw.width, raw.height, SIZE, SIZE)
            ByteArray(near.size) { (near[it].coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte() }
        }.getOrNull() else null
        val id = UUID.randomUUID().toString()
        save(context, id, Matte(fromUs, step, count, data, luma, depth))
        return id
    }

    /**
     * EdgeTAM version of the follow: the object is selected on frame [at], then tracked forward to the end and, from a fresh
     * start, backward to the beginning. [frame] gives a picture of [EdgeTam.SIDE] squared; [luma] is filled on the way.
     */
    private fun followWithTam(
        tam: EdgeTam, prompt: ObjectSelect.Prompt, at: Int, count: Int, progress: (Int) -> Unit,
        store: (Int, FloatArray) -> Unit, luma: ByteArray, frame: (Int) -> Bitmap,
    ) {
        var done = 0
        fun pass(order: IntProgression) {
            tam.reset()
            var prev: FloatArray? = null
            for ((n, i) in order.withIndex()) {
                val bmp = frame(i)
                var m: FloatArray? = try { if (n == 0) tam.select(prompt, bmp, 0L) else tam.track(bmp, n * 100L) } catch (e: Exception) { bmp.recycle(); throw e }
                val small = Bitmap.createScaledBitmap(bmp, SIZE, SIZE, true)
                bmp.recycle()
                val px = pixels(small)
                for (j in px.indices) {
                    val c = px[j]
                    luma[i * SIZE * SIZE + j] = (((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8).toByte()
                }
                // Lost for a moment (hidden, out of frame): keep the last good mask so it can be found again.
                if (m != null && m.none { it > 0.5f }) m = null
                if (n == 0 && m == null) throw IllegalStateException("Nothing found there. Tap it, or draw the line tighter around it.")
                prev = m ?: prev
                store(i, prev!!)
                progress((++done * 100 / (count + 1)).coerceAtMost(100))
            }
        }
        pass(at until count)
        if (at > 0) pass(at downTo 0)
    }

    /** The frame stretched to [SIZE] x [SIZE] as packed colours, the space the mattes live in. */
    internal fun pixels(frame: Bitmap): IntArray {
        val scaled = if (frame.width == SIZE && frame.height == SIZE) frame else Bitmap.createScaledBitmap(frame, SIZE, SIZE, true)
        val px = IntArray(SIZE * SIZE).also { scaled.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        if (scaled !== frame) scaled.recycle()
        frame.recycle()
        return px
    }

    private const val SIZE = SelfieSegmenter.SIDE
}
