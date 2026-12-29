package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/**
 * Cinematic focus: the depth model's nearness map ([depthId] names its file in app storage) blurs everything away from
 * the focus distance, live in preview and export. [strength] 0..1 is the blur size, [range] 0..0.5 the nearness band
 * around the focus that stays sharp. [depth] is the focus nearness (1 = nearest, 0 = farthest); each of [keys] moves it
 * at a source time, so focus pulls smoothly from one subject to another. Without the file the clip plays unchanged.
 */
@Serializable
data class Focus(
    val depthId: String,
    val strength: Float = 0.6f,
    val range: Float = 0.12f,
    val depth: Float = 0.7f,
    val keys: List<FocusKey> = emptyList(),
)

/** A focus pull point: at source time [sourceUs] the focus sits at nearness [depth]. */
@Serializable
data class FocusKey(val sourceUs: Long, val depth: Float)
