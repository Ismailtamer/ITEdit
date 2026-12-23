package dev.itedit.core.project

import dev.itedit.core.timeline.FaceMarks
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Pure math around the two on-device face models (N-44): MediaPipe's BlazeFace detector (128 x 128 in, 896 anchors)
 * and the 478-point face landmark model (256 x 256 crop in). Checked against the real models in Python on a portrait.
 */
object FaceMath {
    const val DETECTOR_SIDE = 128
    const val LANDMARK_SIDE = 256
    const val ANCHORS = 896
    const val POINTS = 478

    /** A face box in 0..1 of the frame. */
    data class Box(val cx: Float, val cy: Float, val w: Float, val h: Float, val score: Float)

    /** Anchor centres: a 16 x 16 grid with 2 per cell, then an 8 x 8 grid with 6 per cell. */
    val anchors: List<Pair<Float, Float>> = buildList {
        for ((grid, per) in listOf(16 to 2, 8 to 6)) {
            for (r in 0 until grid) for (c in 0 until grid) repeat(per) { add((c + 0.5f) / grid to (r + 0.5f) / grid) }
        }
    }

    /** The best box of the detector outputs ([regressors] 896 x 16, [scores] 896 raw logits), or null below [minScore]. */
    fun bestFace(regressors: FloatArray, scores: FloatArray, minScore: Float = 0.5f): Box? {
        require(regressors.size >= ANCHORS * 16 && scores.size >= ANCHORS)
        var best = -1
        var bestScore = minScore
        for (i in 0 until ANCHORS) {
            val s = 1f / (1f + exp(-scores[i].coerceIn(-50f, 50f)))
            if (s > bestScore) { bestScore = s; best = i }
        }
        if (best < 0) return null
        val (ax, ay) = anchors[best]
        val o = best * 16
        val side = DETECTOR_SIDE.toFloat()
        return Box(regressors[o] / side + ax, regressors[o + 1] / side + ay, regressors[o + 2] / side, regressors[o + 3] / side, bestScore)
    }

    /** The square crop (centre and side in pixels) the landmark model is fed: the face box 1.5 times larger. */
    fun cropSquare(box: Box, width: Int, height: Int): Triple<Float, Float, Float> =
        Triple(box.cx * width, box.cy * height, maxOf(box.w * width, box.h * height) * 1.5f)

    /** Landmarks in crop pixels (x, y, z triples) to 0..1 of the frame. */
    fun toFrame(raw: FloatArray, centerX: Float, centerY: Float, side: Float, width: Int, height: Int): FloatArray {
        val out = FloatArray(POINTS * 2)
        for (k in 0 until POINTS) {
            out[k * 2] = (centerX - side / 2 + raw[k * 3] / LANDMARK_SIDE * side) / width
            out[k * 2 + 1] = (centerY - side / 2 + raw[k * 3 + 1] / LANDMARK_SIDE * side) / height
        }
        return out
    }

    /** The marks the retouch shader needs, from 478 frame points (x, y pairs, 0..1) of a frame with [aspect] = width / height. */
    fun marks(p: FloatArray, aspect: Float): FaceMarks {
        fun x(i: Int) = p[i * 2]
        fun y(i: Int) = p[i * 2 + 1]
        fun dist(a: Int, b: Int) = hypot((x(a) - x(b)) * aspect, y(a) - y(b))
        fun mid(a: Int, b: Int) = (x(a) + x(b)) / 2f to (y(a) + y(b)) / 2f
        val (cx, cy) = mid(10, 152)
        val eyeR = maxOf(dist(33, 133), dist(362, 263)) * 0.9f
        val (mx, my) = mid(0, 17)
        return FaceMarks(
            cx = (x(234) + x(454)) / 2f, cy = cy, halfW = dist(234, 454) / 2f, halfH = dist(10, 152) / 2f,
            eyeLx = x(468), eyeLy = y(468), eyeRx = x(473), eyeRy = y(473), eyeR = eyeR,
            mouthX = (x(61) + x(291)) / 2f, mouthY = my, mouthHalfW = dist(61, 291) / 2f, mouthHalfH = dist(0, 17) / 2f,
            mouthInnerHalfH = dist(13, 14) / 2f,
            cheekLx = x(205), cheekLy = y(205), cheekRx = x(425), cheekRy = y(425),
            sockLx = mid(33, 133).first, sockLy = mid(33, 133).second, sockRx = mid(362, 263).first, sockRy = mid(362, 263).second,
        ).also { check(cx.isFinite() && mx.isFinite()) }
    }
}
