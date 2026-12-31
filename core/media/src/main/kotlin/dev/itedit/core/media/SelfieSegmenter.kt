package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import java.io.Closeable
import java.io.File

/**
 * On-device subject segmentation (N-09): Google's MediaPipe selfie segmenter (Apache-2.0, 250 KB, shipped in the app)
 * run with LiteRT, the same runtime as the depth model. It finds people; the picture is stretched to 256 x 256 and
 * the answer is a 256 x 256 subject probability map in the same stretched space.
 */
class SelfieSegmenter private constructor(private val model: CompiledModel, private val soft: Boolean = false) : Closeable {

    /** Subject probability 0..1 per pixel, [SIDE] x [SIDE] row by row, top row first. */
    fun segment(picture: Bitmap): FloatArray = if (soft) segmentSoft(picture) else segmentSelfie(picture)

    /** MODNet: 512 x 512 NCHW input in -1..1, soft alpha out; averaged down to [SIDE] so the matte file layout stays the same. */
    private fun segmentSoft(picture: Bitmap): FloatArray {
        val n = SOFT_SIDE
        val scaled = if (picture.width == n && picture.height == n) picture else Bitmap.createScaledBitmap(picture, n, n, true)
        val px = IntArray(n * n).also { scaled.getPixels(it, 0, n, 0, 0, n, n) }
        if (scaled !== picture) scaled.recycle()
        val input = FloatArray(3 * n * n)
        for (i in px.indices) {
            val c = px[i]
            input[i] = ((c shr 16 and 255) / 255f - 0.5f) / 0.5f
            input[n * n + i] = ((c shr 8 and 255) / 255f - 0.5f) / 0.5f
            input[2 * n * n + i] = ((c and 255) / 255f - 0.5f) / 0.5f
        }
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        try {
            inputs[0].writeFloat(input)
            model.run(inputs, outputs)
            val out = outputs[0].readFloat()
            val r = n / SIDE
            return FloatArray(SIDE * SIDE) { i ->
                val x = (i % SIDE) * r
                val y = (i / SIDE) * r
                var sum = 0f
                for (dy in 0 until r) for (dx in 0 until r) sum += out[(y + dy) * n + x + dx]
                (sum / (r * r)).coerceIn(0f, 1f)
            }
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
    }

    private fun segmentSelfie(picture: Bitmap): FloatArray {
        val scaled = if (picture.width == SIDE && picture.height == SIDE) picture else Bitmap.createScaledBitmap(picture, SIDE, SIDE, true)
        val px = IntArray(SIDE * SIDE).also { scaled.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
        if (scaled !== picture) scaled.recycle()
        val input = FloatArray(SIDE * SIDE * 3)
        for (i in px.indices) {
            val c = px[i]
            input[i * 3] = (c shr 16 and 255) / 255f
            input[i * 3 + 1] = (c shr 8 and 255) / 255f
            input[i * 3 + 2] = (c and 255) / 255f
        }
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        try {
            inputs[0].writeFloat(input)
            model.run(inputs, outputs)
            val out = outputs[0].readFloat()
            return FloatArray(SIDE * SIDE) { out[it].coerceIn(0f, 1f) }
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
    }

    override fun close() = model.close()

    companion object {
        const val SIDE = 256
        private const val SOFT_SIDE = 512
        private const val ASSET = "models/selfie_segmenter.tflite"

        /** Loads the bundled model (GPU, else CPU). Call off the main thread. */
        fun open(context: Context): SelfieSegmenter {
            val file = File(context.filesDir, "models/selfie_segmenter.tflite")
            if (file.length() < 1000) {
                file.parentFile?.mkdirs()
                context.assets.open(ASSET).use { src -> file.outputStream().use { src.copyTo(it) } }
            }
            val path = file.absolutePath
            val model = runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
            return SelfieSegmenter(model)
        }

        /** Loads the downloaded MODNet model ([Modnet]; GPU, else CPU) as a soft-edged people segmenter. Call off the main thread. */
        fun openSoft(context: Context): SelfieSegmenter {
            val path = Modnet.modelFile(context).absolutePath
            val model = runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
            return SelfieSegmenter(model, soft = true)
        }
    }
}
