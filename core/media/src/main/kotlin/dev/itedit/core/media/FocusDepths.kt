package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.DepthLayers
import dev.itedit.core.project.FocusMath
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

/** Depth samples for [dev.itedit.core.timeline.Focus]: [count] nearness maps of [SIDE] squared (8 bit, 255 = near), one every [stepUs] from [startUs]. */
class DepthTrack(val startUs: Long, val stepUs: Long, val count: Int, val data: ByteArray) {
    /** Nearness 0..1 at (x, y) in 0..1 of the frame, blended between the two samples around [sourceUs]. */
    fun nearAt(sourceUs: Long, x: Float, y: Float): Float {
        val at = dev.itedit.core.project.CutoutMath.frameAt(sourceUs, startUs, stepUs, count)
        val px = (x.coerceIn(0f, 1f) * (FocusDepths.SIDE - 1)).toInt()
        val py = (y.coerceIn(0f, 1f) * (FocusDepths.SIDE - 1)).toInt()
        val a = (data[at.index * FocusDepths.SIDE * FocusDepths.SIDE + py * FocusDepths.SIDE + px].toInt() and 255) / 255f
        val b = (data[minOf(at.index + 1, count - 1) * FocusDepths.SIDE * FocusDepths.SIDE + py * FocusDepths.SIDE + px].toInt() and 255) / 255f
        return a + (b - a) * at.frac
    }
}

/**
 * Cinematic focus depth files. Analysis runs the depth model on a frame every [FocusMath.stepUs] of the clip, on the
 * device; renderer and editor read the same file, so preview and export agree. Not part of project archives: without
 * the file the clip plays unchanged.
 */
object FocusDepths {
    const val SIDE = 96

    private fun file(context: Context, id: String) = File(context.filesDir, "focus/" + id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".depth")

    fun load(context: Context, id: String): DepthTrack? = runCatching {
        DataInputStream(file(context, id).inputStream().buffered()).use { input ->
            val count = input.readInt()
            val start = input.readLong()
            val step = input.readLong()
            DepthTrack(start, step, count, ByteArray(count * SIDE * SIDE).also { input.readFully(it) })
        }
    }.getOrNull()

    fun delete(context: Context, id: String) {
        file(context, id).delete()
    }

    /** True when [a] runs against [b] (the model's depth is larger for far things), judged on a sample. */
    private fun inverted(raw: FloatArray, near: FloatArray): Boolean {
        val step = maxOf(1, raw.size / 4096)
        var sum = 0.0
        var i = 0
        while (i < raw.size) { sum += (raw[i] - raw[0]) * (near[i] - near[0]); i += step }
        return sum < 0
    }

    /** Runs the depth model over [fromUs, toUs) of [media] (a photo: once) and stores the track; returns its id. [progress] gets 0..100. Slow: call off the main thread. */
    fun build(
        context: Context, media: MediaRef, uri: Uri, fromUs: Long, toUs: Long,
        open: () -> DepthEstimator = { DepthEstimator.open(context) },
        progress: (Int) -> Unit = {},
    ): String {
        val image = media.kind == MediaKind.IMAGE
        val step = if (image) 1_000_000L else FocusMath.stepUs(toUs - fromUs)
        val count = if (image) 1 else FocusMath.sampleCount(toUs - fromUs, step)
        val data = ByteArray(count * SIDE * SIDE)
        val retriever = if (image) null else MediaMetadataRetriever().apply { setDataSource(context, uri) }
        try {
            open().use { depth ->
                var flip: Boolean? = null
                for (i in 0 until count) {
                    val us = minOf(fromUs + i * step, maxOf(fromUs, toUs - 1))
                    val frame: Bitmap = (if (image) FrameGrabber.still(context, media, uri, 0, 896)
                    else retriever!!.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 896, 896))
                        ?: throw IllegalStateException("Could not read the picture")
                    val raw = depth.estimate(frame)
                    frame.recycle()
                    var near = DepthLayers.nearness(raw.values, raw.width, raw.height, false)
                    // The model's sign is guessed per picture; fix it from the first frame so focus does not flip mid-clip.
                    val inv = inverted(raw.values, near)
                    if (flip == null) flip = inv else if (inv != flip) near = FloatArray(near.size) { 1f - near[it] }
                    val small = DepthLayers.resample(near, raw.width, raw.height, SIDE, SIDE)
                    for (j in small.indices) data[i * SIDE * SIDE + j] = (small[j].coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                    progress((i + 1) * 100 / count)
                }
            }
        } finally {
            retriever?.release()
        }
        val id = UUID.randomUUID().toString()
        val f = file(context, id).also { it.parentFile?.mkdirs() }
        DataOutputStream(f.outputStream().buffered()).use { out ->
            out.writeInt(count)
            out.writeLong(fromUs)
            out.writeLong(step)
            out.write(data)
        }
        return id
    }
}
