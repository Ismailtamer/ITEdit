package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * Where the face is in the source frame, found on the device once (N-44). Positions are 0..1 of the frame, origin
 * top left; sizes are in frame-heights (so they do not depend on the aspect ratio). A face found on one frame is
 * used for the whole clip, so it suits shots where the person stays put; pin it with Track for a moving one.
 */
@Serializable
data class FaceMarks(
    val cx: Float, val cy: Float, val halfW: Float, val halfH: Float,
    val eyeLx: Float, val eyeLy: Float, val eyeRx: Float, val eyeRy: Float, val eyeR: Float,
    val mouthX: Float, val mouthY: Float, val mouthHalfW: Float, val mouthHalfH: Float, val mouthInnerHalfH: Float,
    val cheekLx: Float, val cheekLy: Float, val cheekRx: Float, val cheekRy: Float,
    /** Middle of each eye opening (eye-corner midpoints); negative = unknown (marks saved before eye contact existed). */
    val sockLx: Float = -1f, val sockLy: Float = -1f, val sockRx: Float = -1f, val sockRy: Float = -1f,
)

/**
 * Face retouch (N-44): slim face, bigger eyes, lip colour, blush and teeth whitening, 0..1 each. Live in preview and
 * export, nothing baked into the source; the sliders stay editable. [face] is where to apply them.
 */
@Serializable
data class Retouch(
    val face: FaceMarks,
    val slim: Float = 0f,
    val eyes: Float = 0f,
    val lips: Float = 0f,
    val blush: Float = 0f,
    val teeth: Float = 0f,
    /** Eye contact: moves each iris toward the middle of its eye opening, 0..1 (needs marks with eye-socket centres). */
    val gaze: Float = 0f,
) {
    init {
        require(listOf(slim, eyes, lips, blush, teeth, gaze).all { it in 0f..1f }) { "Retouch amounts must be 0..1" }
    }
}
