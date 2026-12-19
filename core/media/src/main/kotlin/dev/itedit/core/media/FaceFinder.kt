package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import dev.itedit.core.project.FaceMath
import dev.itedit.core.timeline.FaceMarks
import java.io.Closeable
import java.io.File

/**
 * On-device face finder (N-44): Google's MediaPipe BlazeFace detector and 478-point face landmark model (Apache-2.0,
 * 2.8 MB together, shipped in the app) run with LiteRT, like the cutout segmenter. Finds the largest face in a still
 * and returns where its eyes, mouth and cheeks are. Upright faces only. All maths is in [FaceMath].
 */
class FaceFinder private constructor(private val detector: CompiledModel, private val landmarks: CompiledModel) : Closeable {

    /** The most likely face of [frame] (any size), or null when there is none. */
    fun find(frame: Bitmap): FaceMarks? {
        val box = detect(frame) ?: return null
        val (cx, cy, side) = FaceMath.cropSquare(box, frame.width, frame.height)
        val raw = landmarks(frame, cx, cy, side) ?: return null
        val points = FaceMath.toFrame(raw, cx, cy, side, frame.width, frame.height)
        return FaceMath.marks(points, frame.width.toFloat() / frame.height)
    }

    private fun detect(frame: Bitmap): FaceMath.Box? {
        val s = FaceMath.DETECTOR_SIDE
        val scaled = Bitmap.createScaledBitmap(frame, s, s, true)
        val input = pixels(scaled, 127.5f, 127.5f)
        if (scaled !== frame) scaled.recycle()
        val outs = run(detector, input)
        val regressors = outs.firstOrNull { it.size >= FaceMath.ANCHORS * 16 } ?: return null
        val scores = outs.firstOrNull { it.size == FaceMath.ANCHORS } ?: return null
        return FaceMath.bestFace(regressors, scores)
    }

    /** The 478 x 3 landmark values in crop pixels, or null when the model says there is no face in the crop. */
    private fun landmarks(frame: Bitmap, cx: Float, cy: Float, side: Float): FloatArray? {
        val s = FaceMath.LANDMARK_SIDE
        val crop = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply {
            postTranslate(-(cx - side / 2), -(cy - side / 2))
            postScale(s / side, s / side)
        }
        Canvas(crop).drawBitmap(frame, m, Paint(Paint.FILTER_BITMAP_FLAG))
        val input = pixels(crop, 0f, 255f)
        crop.recycle()
        val outs = run(landmarks, input)
        return outs.firstOrNull { it.size >= FaceMath.POINTS * 3 }
    }

    /** Runs [model] and returns every output as floats. */
    private fun run(model: CompiledModel, input: FloatArray): List<FloatArray> {
        val inputs = model.createInputBuffers()
        val outputs = model.createOutputBuffers()
        try {
            inputs[0].writeFloat(input)
            model.run(inputs, outputs)
            return outputs.map { it.readFloat() }
        } finally {
            inputs.forEach { it.close() }
            outputs.forEach { it.close() }
        }
    }

    private fun pixels(b: Bitmap, sub: Float, div: Float): FloatArray {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val out = FloatArray(px.size * 3)
        for (i in px.indices) {
            val c = px[i]
            out[i * 3] = ((c shr 16 and 255) - sub) / div
            out[i * 3 + 1] = ((c shr 8 and 255) - sub) / div
            out[i * 3 + 2] = ((c and 255) - sub) / div
        }
        return out
    }

    override fun close() {
        detector.close()
        landmarks.close()
    }

    companion object {
        /** Loads the bundled models (GPU, else CPU). Call off the main thread. */
        fun open(context: Context): FaceFinder = FaceFinder(load(context, "face_detector"), load(context, "face_landmarks_detector"))

        private fun load(context: Context, name: String): CompiledModel {
            val file = File(context.filesDir, "models/$name.tflite")
            if (file.length() < 1000) {
                file.parentFile?.mkdirs()
                context.assets.open("models/$name.tflite").use { src -> file.outputStream().use { src.copyTo(it) } }
            }
            val path = file.absolutePath
            return runCatching { CompiledModel.create(path, CompiledModel.Options(Accelerator.GPU)) }
                .getOrElse { CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU)) }
        }
    }
}
