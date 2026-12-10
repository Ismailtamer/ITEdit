package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** What fills the frame around a main-track clip whose shape differs from the export shape (N-07). */
@Serializable
enum class CanvasKind(val label: String) { BLUR("Blur"), COLOR("Colour"), GRADIENT("Gradient") }

/**
 * Background canvas (N-07): instead of black bars, the clip sits on a blurred, cover-scaled copy of itself, a
 * solid colour, or a top-to-bottom gradient ([color] top, [color2] bottom). Also shows when the clip is scaled
 * down or moved. [blur] 0..1 is the blur radius (0.1..1 of a small fraction of the frame).
 */
@Serializable
data class Canvas(
    val kind: CanvasKind = CanvasKind.BLUR,
    val blur: Float = 0.5f,
    val color: Int = 0xFF000000.toInt(),
    val color2: Int = 0xFF3949AB.toInt(),
)
