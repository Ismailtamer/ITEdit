package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import dev.itedit.core.project.Inpainting
import java.io.Closeable
import java.io.File

/**
 * AI fill for the eraser (P3-08c): MI-GAN 512 (MIT, Picsart) converted for LiteRT by litert-community, a mobile-sized
 * inpainting network like LaMa but 16 MB. The model sees a 512 px square around the marked areas and paints what
 * belongs there. The file is downloaded once, on request.
 */
class Inpainter private constructor(private val model: CompiledModel) : Closeable {

    /** A copy of [src] with the pixels where [mask] (coverage 0..1, [src] size, row by row) is set painted by the model. */
    fun fill(src: Bitmap, mask: FloatArray): Bitmap {
        val (wx, wy, side) = Inpainting.window(mask, src.width, src.height) ?: return src.copy(Bitmap.Config.ARGB_8888, true)
        val s = Inpainting.SIDE
        val crop = Bitmap.createBitmap(src, wx, wy, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, s, s, true)
        val px = IntArray(s * s).also { scaled.getPixels(it, 0, s, 0, 0, s, s) }
        // Marks at model size by nearest sample.
        val small = FloatArray(s * s) { i -> mask[(wy + (i / s) * side / s) * src.width + wx + (i % s) * side / s] }
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        val painted = try {
            inputs[0].writeFloat(Inpainting.pack(px, Inpainting.holes(small)))
            model.run(inputs, outputs)
            Inpainting.unpack(outputs[0].readFloat())
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
        val patch = Bitmap.createBitmap(painted, s, s, Bitmap.Config.ARGB_8888)
        val back = Bitmap.createScaledBitmap(patch, side, side, true)
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val bp = IntArray(side * side).also { back.getPixels(it, 0, side, 0, 0, side, side) }
        for (y in 0 until side) for (x in 0 until side) {
            if (mask[(wy + y) * src.width + wx + x] >= 0.002f) out.setPixel(wx + x, wy + y, bp[y * side + x])
        }
        return out
    }

    override fun close() = model.close()

    companion object {
        const val URL = "https://huggingface.co/litert-community/MI-GAN-512-Places2-LiteRT/resolve/main/migan_fp16.tflite"
        const val APPROX_MB = 16
        const val MIN_BYTES = 10_000_000L

        fun modelFile(context: Context) = File(context.filesDir, "models/migan_fp16.tflite")

        fun installed(context: Context) = modelFile(context).length() > MIN_BYTES

        /** The picture the shader reads (see `Erase.patch`). */
        fun patchFile(context: Context, key: String) = File(context.filesDir, "erase/$key.png")

        /** Loads the model (GPU, else CPU). Call off the main thread. */
        fun open(context: Context): Inpainter {
            val path = modelFile(context).absolutePath
            val model = runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
            return Inpainter(model)
        }
    }
}
