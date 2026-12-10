package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import java.io.Closeable
import java.io.File

/**
 * On-device depth (P3-07): Depth Anything 3 Small (Apache-2.0) converted for LiteRT by litert-community, run on
 * the GPU with CPU fallback. The model takes a portrait 504 x 896 picture, so landscape photos are turned a quarter
 * turn on the way in and back on the way out. The model file is downloaded once, on request (about 55 MB).
 */
class DepthEstimator private constructor(private val model: CompiledModel) : Closeable {

    /** A raw depth map: [values] row by row, [width] x [height], upright like the photo. */
    data class DepthMap(val values: FloatArray, val width: Int, val height: Int)

    fun estimate(photo: Bitmap): DepthMap {
        val landscape = photo.width > photo.height
        // Landscape photos are scaled to 896 x 504 and read turned a quarter turn clockwise.
        val scaled = if (landscape) Bitmap.createScaledBitmap(photo, H, W, true) else Bitmap.createScaledBitmap(photo, W, H, true)
        val px = IntArray(W * H).also { scaled.getPixels(it, 0, scaled.width, 0, 0, scaled.width, scaled.height) }
        if (scaled !== photo) scaled.recycle()
        val input = FloatArray(3 * W * H)
        for (y in 0 until H) for (x in 0 until W) {
            // Portrait pixel (x, y) comes from landscape pixel (y, W - 1 - x).
            val c = if (landscape) px[(W - 1 - x) * H + y] else px[y * W + x]
            val i = y * W + x
            input[i] = ((c shr 16 and 255) / 255f - MEAN[0]) / STD[0]
            input[W * H + i] = ((c shr 8 and 255) / 255f - MEAN[1]) / STD[1]
            input[2 * W * H + i] = ((c and 255) / 255f - MEAN[2]) / STD[2]
        }
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        try {
            inputs[0].writeFloat(input)
            model.run(inputs, outputs)
            val out = outputs[0].readFloat()
            if (!landscape) return DepthMap(out, W, H)
            // Back to landscape: pixel (lx, ly) of the 896 x 504 map is portrait pixel (W - 1 - ly, lx).
            return DepthMap(FloatArray(H * W) { i -> out[(i % H) * W + (W - 1 - i / H)] }, H, W)
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
    }

    override fun close() = model.close()

    companion object {
        const val URL = "https://huggingface.co/litert-community/Depth-Anything-3-Small/resolve/main/da3_small_gpu_fp16.tflite"
        const val APPROX_MB = 55
        private const val MIN_BYTES = 40_000_000L
        private const val W = 504
        private const val H = 896
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        fun modelFile(context: Context) = File(context.filesDir, "models/da3_small_gpu_fp16.tflite")

        fun installed(context: Context) = modelFile(context).length() > MIN_BYTES

        /** Loads the model (GPU, else CPU). Slow the first time; call off the main thread. */
        fun open(context: Context): DepthEstimator {
            val path = modelFile(context).absolutePath
            val model = runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
            return DepthEstimator(model)
        }
    }
}
