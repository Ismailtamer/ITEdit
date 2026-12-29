package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.media.EdgeTam
import dev.itedit.core.media.SelfieSegmenter
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.ObjectSelect
import dev.itedit.core.project.Reframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Finds the subject for auto-reframe (P3-03), on the phone: samples small frames, takes the biggest face
 * (Android's built-in face detector, no model download), and falls back to where the picture moves most.
 */
internal object ReframeAnalyzer {

    private const val STEP_US = 250_000L
    private const val MAX_SAMPLES = 240
    private const val FRAME_PX = 320
    private const val MOTION_PX = 64
    private const val MIN_CONFIDENCE = 0.3f

    /** Width / height as shown (rotation applied), or null if unknown. */
    fun displayAspect(m: MediaRef): Float? {
        if (m.width <= 0 || m.height <= 0) return null
        val turned = m.rotationDegrees % 180 != 0
        return if (turned) m.height.toFloat() / m.width else m.width.toFloat() / m.height
    }

    suspend fun analyze(
        context: Context,
        uri: Uri,
        media: MediaRef,
        fromUs: Long,
        toUs: Long,
        horizontal: Boolean,
        onProgress: (Int) -> Unit,
    ): List<Reframe.Sample> = withContext(Dispatchers.Default) {
        val step = maxOf(STEP_US, (toUs - fromUs) / MAX_SAMPLES)
        val landscape = (displayAspect(media) ?: 1f) >= 1f
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val out = mutableListOf<Reframe.Sample>()
            var prevGrey: ByteArray? = null
            var t = fromUs
            while (t < toUs) {
                ensureActive()
                val raw = retriever.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, FRAME_PX, FRAME_PX)
                if (raw == null) {
                    out += Reframe.Sample(t, null)
                } else {
                    val frame = upright(raw, media.rotationDegrees, landscape)
                    val grey = grey(frame)
                    val center = face(frame, horizontal)
                        ?: prevGrey?.takeIf { it.size == grey.size }?.let { Reframe.motionCenter(it, grey, MOTION_PX, grey.size / MOTION_PX, horizontal) }
                    prevGrey = grey
                    out += Reframe.Sample(t, center)
                    frame.recycle()
                }
                onProgress(((t - fromUs) * 100 / (toUs - fromUs).coerceAtLeast(1)).toInt())
                t += step
            }
            out
        } finally {
            retriever.release()
        }
    }

    /**
     * Follows the object [prompt] names on the picture at [pickUs] (EdgeTAM, the model download is the caller's job) and
     * reports where it is, in the same samples as [analyze]. Frames where it is hidden give null, so the camera holds.
     */
    suspend fun analyzeObject(
        context: Context,
        uri: Uri,
        media: MediaRef,
        fromUs: Long,
        toUs: Long,
        pickUs: Long,
        prompt: ObjectSelect.Prompt,
        horizontal: Boolean,
        onProgress: (Int) -> Unit,
    ): List<Reframe.Sample> = withContext(Dispatchers.Default) {
        val step = maxOf(STEP_US, (toUs - fromUs) / MAX_SAMPLES)
        // The pick time is a sample itself, so the object is selected on exactly the picture that was tapped.
        val times = (generateSequence(fromUs) { it + step }.takeWhile { it < toUs } + pickUs.coerceIn(fromUs, toUs - 1)).distinct().sorted().toList()
        val at = times.indexOf(pickUs.coerceIn(fromUs, toUs - 1))
        val landscape = (displayAspect(media) ?: 1f) >= 1f
        val centers = arrayOfNulls<Float>(times.size)
        val ctx = kotlin.coroutines.coroutineContext
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            EdgeTam.open(context).use { tam ->
                var done = 0
                // Forward from the pick frame, then back from it with a fresh start.
                fun pass(order: IntProgression) {
                    tam.reset()
                    for ((n, i) in order.withIndex()) {
                        ctx.ensureActive()
                        val raw = retriever.getScaledFrameAtTime(times[i], MediaMetadataRetriever.OPTION_CLOSEST, EdgeTam.SIDE, EdgeTam.SIDE)
                            ?: throw IllegalStateException("Could not read the picture")
                        val frame = upright(raw, media.rotationDegrees, landscape)
                        val mask = if (n == 0) tam.select(prompt, frame, 0L) else tam.track(frame, n * 100L)
                        frame.recycle()
                        centers[i] = mask?.let { centroid(it, horizontal) }
                        if (n == 0 && centers[i] == null) throw IllegalStateException("Nothing found there. Tap the object, or draw a line around it.")
                        onProgress((++done * 100 / (times.size + 1)).coerceAtMost(100))
                    }
                }
                pass(at until times.size)
                if (at > 0) pass(at downTo 0)
            }
        } finally {
            retriever.release()
        }
        times.mapIndexed { i, t -> Reframe.Sample(t, centers[i]) }
    }

    /** Middle of the mask along the pan axis, 0..1, or null when the mask is empty. */
    private fun centroid(mask: FloatArray, horizontal: Boolean): Float? {
        val side = SelfieSegmenter.SIDE
        var sum = 0L
        var n = 0
        for (i in mask.indices) if (mask[i] > 0.5f) { sum += if (horizontal) i % side else i / side; n++ }
        return if (n == 0) null else (sum.toFloat() / n + 0.5f) / side
    }

    /** Some devices hand back frames before rotation: turn them so they match the shown picture. */
    private fun upright(b: Bitmap, rotation: Int, landscape: Boolean): Bitmap {
        if (rotation % 180 == 0 || (b.width >= b.height) == landscape) return b
        val m = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
    }

    /** Center of the biggest confident face along the pan axis, 0..1. */
    private fun face(b: Bitmap, horizontal: Boolean): Float? {
        val w = b.width and 1.inv() // the detector needs an even width
        if (w < 2 || b.height < 2) return null
        val rgb = Bitmap.createScaledBitmap(b, w, b.height, true).copy(Bitmap.Config.RGB_565, false)
        val faces = arrayOfNulls<FaceDetector.Face>(4)
        val found = FaceDetector(w, rgb.height, faces.size).findFaces(rgb, faces)
        rgb.recycle()
        val best = faces.take(found).filterNotNull().filter { it.confidence() >= MIN_CONFIDENCE }.maxByOrNull { it.eyesDistance() } ?: return null
        val p = PointF().also(best::getMidPoint)
        return if (horizontal) p.x / w else p.y / b.height
    }

    /** Small grey copy for the motion fallback, [MOTION_PX] wide. */
    private fun grey(b: Bitmap): ByteArray {
        val h = maxOf(1, MOTION_PX * b.height / b.width)
        val small = Bitmap.createScaledBitmap(b, MOTION_PX, h, true)
        val px = IntArray(MOTION_PX * h)
        small.getPixels(px, 0, MOTION_PX, 0, 0, MOTION_PX, h)
        if (small !== b) small.recycle()
        return ByteArray(px.size) { i ->
            val c = px[i]
            ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000).toByte()
        }
    }
}
