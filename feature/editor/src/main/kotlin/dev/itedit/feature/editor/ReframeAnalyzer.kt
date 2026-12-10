package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.Reframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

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
                coroutineContext.ensureActive()
                val raw = retriever.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, FRAME_PX, FRAME_PX)
                if (raw == null) {
                    out += Reframe.Sample(t, null)
                } else {
                    val frame = upright(raw, media.rotationDegrees, landscape)
                    val grey = grey(frame)
                    val center = face(frame, horizontal)
                        ?: prevGrey?.let { Reframe.motionCenter(it, grey, MOTION_PX, grey.size / MOTION_PX, horizontal) }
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
