package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * AI background removal (N-09): keeps the subject of the clip and makes the rest transparent, live in preview and
 * export. The subject matte is made on the device once ([matteId] names its file in app storage); the sliders
 * below only reshape it, so they stay editable and nothing is baked into the source.
 *
 * [softness] 0..1 widens the soft edge, [grow] -1..1 shrinks (negative) or grows the subject, [invert] keeps the
 * background instead. With a missing matte file the clip plays unchanged.
 */
@Serializable
data class Cutout(
    val matteId: String,
    val softness: Float = 0.2f,
    val grow: Float = 0f,
    val invert: Boolean = false,
)
