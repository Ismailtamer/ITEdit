package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import dev.itedit.core.project.FaithfulSr
import dev.itedit.core.project.Upscaling
import java.io.Closeable
import java.io.File

/**
 * On-device 4x super-resolution (N-27): EDSR-base x4 (Apache-2.0, 7.7 MB) converted for LiteRT by litert-community.
 * The network takes 128 x 128 RGB tiles (0..1, NCHW) and returns 512 x 512; [Upscaling.tiles] splits a picture
 * into windows and each result keeps only the tile's middle. GPU with CPU fallback.
 */
class Upscaler private constructor(private val model: CompiledModel) : Closeable {

    /** Returns [src] enlarged 4x. [onProgress] gets 0..1 after each tile. Call off the main thread. */
    fun upscale(src: Bitmap, onProgress: (Float) -> Unit = {}): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val out = Bitmap.createBitmap(w * S, h * S, Bitmap.Config.ARGB_8888)
        val tiles = Upscaling.tiles(w, h)
        val input = FloatArray(3 * T * T)
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        try {
            val tileOut = IntArray(T * S * T * S)
            tiles.forEachIndexed { n, t ->
                for (y in 0 until T) for (x in 0 until T) {
                    // Pictures under 128 px are padded by repeating their edge.
                    val c = px[minOf(t.y + y, h - 1) * w + minOf(t.x + x, w - 1)]
                    val i = y * T + x
                    input[i] = (c shr 16 and 255) / 255f
                    input[T * T + i] = (c shr 8 and 255) / 255f
                    input[2 * T * T + i] = (c and 255) / 255f
                }
                inputs[0].writeFloat(input)
                model.run(inputs, outputs)
                val r = outputs[0].readFloat()
                val plane = T * S * T * S
                for (i in 0 until plane) {
                    tileOut[i] = (255 shl 24) or (to255(r[i]) shl 16) or (to255(r[plane + i]) shl 8) or to255(r[2 * plane + i])
                }
                val side = T * S
                val kx = (t.keepX - t.x) * S
                val ky = (t.keepY - t.y) * S
                out.setPixels(tileOut, ky * side + kx, side, t.keepX * S, t.keepY * S, t.keepW * S, t.keepH * S)
                onProgress((n + 1f) / tiles.size)
            }
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
        // Faithful step: the result must shrink back to the source, so faces and colours stay true to the original.
        val big = IntArray(w * S * h * S).also { out.getPixels(it, 0, w * S, 0, 0, w * S, h * S) }
        FaithfulSr.backProject(big, px, w, h, S)
        out.setPixels(big, 0, w * S, 0, 0, w * S, h * S)
        return out
    }

    private fun to255(v: Float): Int = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    override fun close() = model.close()

    companion object {
        const val URL = "https://huggingface.co/litert-community/EDSR-x4-LiteRT/resolve/main/edsr.tflite"
        const val APPROX_MB = 8
        private const val MIN_BYTES = 5_000_000L
        private const val T = Upscaling.TILE
        private const val S = Upscaling.SCALE

        fun modelFile(context: Context) = File(context.filesDir, "models/edsr_x4.tflite")

        fun installed(context: Context) = modelFile(context).length() > MIN_BYTES

        fun open(context: Context): Upscaler {
            val path = modelFile(context).absolutePath
            val model = runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
            return Upscaler(model)
        }
    }
}
