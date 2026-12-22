package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * AI background removal (N-09): keeps the subject of the clip and makes the rest transparent, live in preview and
 * export. The subject matte is made on the device once ([matteId] names its file in app storage); the sliders
 * below only reshape it, so they stay editable and nothing is baked into the source.
 *
 * [softness] 0..1 widens the soft edge, [grow] -1..1 shrinks (negative) or grows the subject, [invert] keeps the
 * background instead. With a missing matte file the clip plays unchanged.
 *
 * Blend helpers for putting the cut-out into another shot: [match] 0..1 pulls the colours towards the video below
 * ([matchGain] and [matchBias] per RGB channel, measured once at edit time), and [shadow] 0..1 drops a soft shadow
 * of the subject, [shadowSoft] 0..1 wide, moved by ([shadowDx], [shadowDy]) as fractions of the frame.
 */
@Serializable
data class Cutout(
    val matteId: String,
    val softness: Float = 0.2f,
    val grow: Float = 0f,
    val invert: Boolean = false,
    val match: Float = 0f,
    val matchGain: List<Float> = listOf(1f, 1f, 1f),
    val matchBias: List<Float> = listOf(0f, 0f, 0f),
    val shadow: Float = 0f,
    val shadowSoft: Float = 0.5f,
    val shadowDx: Float = 0.02f,
    val shadowDy: Float = 0.03f,
)
