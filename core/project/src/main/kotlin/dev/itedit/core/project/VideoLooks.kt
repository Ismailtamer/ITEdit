package dev.itedit.core.project

import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EffectKind

/**
 * Built-in clip looks (colour grade plus effect stack) inspired by the moods of styles in the MIT-licensed
 * doorlessai/explainer-video (see catalog/EXPLAINER-NOTICE.txt). Only the mood is matched, with ITEdit's own grade and
 * effects; the originals' 3D scenes, camera moves and backgrounds are not reproduced. They show in the Presets list.
 */
object VideoLooks {
    private fun fx(kind: EffectKind, intensity: Float = 0.5f) = ClipEffect(kind, intensity)

    val all: List<ClipPreset> = listOf(
        ClipPreset(
            "Look: Noir dossier",
            color = ColorAdjust(saturation = -0.7f, contrast = 0.25f, brightness = -0.05f, shadows = -0.2f, vignette = 0.45f),
            effects = listOf(fx(EffectKind.GRAIN, 0.35f)),
        ),
        ClipPreset(
            "Look: Ink essay",
            color = ColorAdjust(contrast = 0.35f, highlights = -0.1f, vignette = 0.3f),
            effects = listOf(fx(EffectKind.BLACK_WHITE, 1f), fx(EffectKind.GRAIN, 0.3f)),
        ),
        ClipPreset(
            "Look: Vintage collage",
            color = ColorAdjust(saturation = -0.2f, temperature = 0.25f, contrast = -0.1f, vignette = 0.25f),
            effects = listOf(fx(EffectKind.SEPIA, 0.45f), fx(EffectKind.GRAIN, 0.4f)),
        ),
        ClipPreset(
            "Look: Night mystery",
            color = ColorAdjust(temperature = -0.3f, brightness = -0.1f, contrast = 0.2f, saturation = -0.15f, vignette = 0.5f),
            effects = listOf(fx(EffectKind.SOFT_GLOW, 0.25f)),
        ),
        ClipPreset(
            "Look: Pop stomp",
            color = ColorAdjust(saturation = 0.35f, contrast = 0.3f, vibrance = 0.2f),
            effects = listOf(fx(EffectKind.ZOOM_PULSE, 0.4f), fx(EffectKind.RGB_SPLIT, 0.25f)),
        ),
        ClipPreset(
            "Look: Liquid glass",
            color = ColorAdjust(brightness = 0.08f, contrast = -0.1f, saturation = 0.1f, temperature = -0.1f),
            effects = listOf(fx(EffectKind.SOFT_GLOW, 0.5f)),
        ),
    )

    private val names = all.mapTo(HashSet()) { it.name }

    fun isBuiltIn(name: String) = name in names
}
