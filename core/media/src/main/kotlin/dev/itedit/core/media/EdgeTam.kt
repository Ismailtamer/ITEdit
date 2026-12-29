package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.masktracker.MaskTracker
import com.google.mediapipe.tasks.vision.masktracker.MaskTrackerOptions
import com.google.mediapipe.tasks.vision.masktracker.ObjectSelection
import dev.itedit.core.project.ObjectSelect
import java.io.Closeable
import java.io.File
import java.security.MessageDigest

/**
 * Tap-to-select any object, and follow it (EdgeTAM, Apache-2.0): Meta's on-device "track anything" model packaged by Google for
 * MediaPipe's Mask Tracker. One tap, box or loose line on one frame gives the object; the next frames give its mask. The
 * model file (about 37 MB) is an optional download; without it the colour based [ObjectSelect] is used. Nothing is
 * sent anywhere: the MediaPipe telemetry libraries are left out of the app.
 */
class EdgeTam private constructor(private val tracker: MaskTracker) : Closeable {

    /** Selects the object [prompt] names (corners 0..1) on [frame] and returns its mask there, or null if nothing was found. */
    fun select(prompt: ObjectSelect.Prompt, frame: Bitmap, timestampMs: Long): FloatArray? {
        tracker.addObject(ID, selection(prompt))
        return track(frame, timestampMs)
    }

    /** Mask of the followed object on [frame] ([SIDE] squared, stretched), 0..1 per pixel at [SelfieSegmenter.SIDE] squared; null if lost. */
    fun track(frame: Bitmap, timestampMs: Long): FloatArray? {
        val result = tracker.trackForVideo(BitmapImageBuilder(frame).build(), timestampMs)
        val mask = result.masks().firstOrNull() ?: return null
        return resample(mask)
    }

    /** Forgets the object, so a new one can be selected (and timestamps may start again). */
    fun reset() = tracker.reset()

    override fun close() = tracker.close()

    private fun selection(prompt: ObjectSelect.Prompt): ObjectSelection = when (prompt) {
        is ObjectSelect.Prompt.Tap -> ObjectSelection.ofPositivePoint(prompt.x.coerceIn(0f, 1f), prompt.y.coerceIn(0f, 1f))
        is ObjectSelect.Prompt.Box -> ObjectSelection.ofBox(RectF(minOf(prompt.x0, prompt.x1), minOf(prompt.y0, prompt.y1), maxOf(prompt.x0, prompt.x1), maxOf(prompt.y0, prompt.y1)))
        // A loose line: its bounding box names the thing.
        is ObjectSelect.Prompt.Lasso -> {
            val xs = prompt.points.map { it.first }
            val ys = prompt.points.map { it.second }
            ObjectSelection.ofBox(RectF(xs.min().coerceIn(0f, 1f), ys.min().coerceIn(0f, 1f), xs.max().coerceIn(0f, 1f), ys.max().coerceIn(0f, 1f)))
        }
    }

    /** Reads the mask picture (8 bit, 32 bit float or colour, whichever the task gives) into the matte space. */
    private fun resample(mask: MPImage): FloatArray {
        val w = mask.width
        val h = mask.height
        val buf = ByteBufferExtractor.extract(mask).also { it.rewind() }
        val side = SelfieSegmenter.SIDE
        val values = FloatArray(w * h)
        when (mask.containedImageProperties.firstOrNull()?.imageFormat) {
            MPImage.IMAGE_FORMAT_VEC32F1 -> {
                val f = buf.asFloatBuffer()
                for (i in values.indices) values[i] = f.get(i)
                // Logits (below 0 somewhere) become probabilities.
                if (values.any { it < 0f }) for (i in values.indices) values[i] = 1f / (1f + Math.exp(-values[i].toDouble()).toFloat())
            }
            MPImage.IMAGE_FORMAT_RGBA -> for (i in values.indices) values[i] = (buf.get(i * 4).toInt() and 255) / 255f
            else -> for (i in values.indices) values[i] = (buf.get(i).toInt() and 255) / 255f
        }
        return FloatArray(side * side) { i ->
            val x = (i % side) * w / side
            val y = (i / side) * h / side
            values[y * w + x]
        }
    }

    companion object {
        /** The picture size the model works at (the 512 variant). */
        const val SIDE = 512
        const val APPROX_MB = 37
        const val URL = "https://huggingface.co/litert-community/MediaPipe-MaskTracker-EdgeTAM/resolve/main/edgetam_S512_m2_fp16.task"
        const val MIN_BYTES = 36_000_000L
        private const val SHA256 = "7db57811cc546e85f6437bf84f99b32ed9d01da563e202fd9148124246aa8c5e"
        private const val ID = 1

        fun modelFile(context: Context) = File(context.filesDir, "models/edgetam_S512_m2_fp16.task")

        fun installed(context: Context) = modelFile(context).length() >= MIN_BYTES

        /** True when [file] is the published model (the task memory-maps it, so a damaged file must never be loaded). */
        fun verified(file: File): Boolean = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) } == SHA256
        }.getOrDefault(false)

        /** Loads the model (GPU, else CPU). Slow the first time; call off the main thread. */
        fun open(context: Context): EdgeTam {
            fun create(delegate: Delegate) = MaskTracker.createFromOptions(
                context,
                MaskTrackerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath(modelFile(context).absolutePath).setDelegate(delegate).build())
                    .setRunningMode(RunningMode.VIDEO)
                    .setEnableRoiTracking(false)
                    .build(),
            )
            return EdgeTam(runCatching { create(Delegate.GPU) }.getOrElse { create(Delegate.CPU) })
        }
    }
}
