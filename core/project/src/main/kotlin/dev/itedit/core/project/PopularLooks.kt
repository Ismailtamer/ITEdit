package dev.itedit.core.project

import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * "Popular templates": looks of the video styles that are trending (cinematic grade, glitch, velocity, VHS, golden
 * tribute and so on), built only from ITEdit's own colour grade, effects and transitions. Only the look is matched,
 * never the original footage, music or timing. The Update button adds more, made from a video the user points at:
 * [fromStats] (on-phone frame measurements, no network) or [fromSpec] (a description from the user's own Gemini key,
 * checked against what ITEdit can do).
 */
object PopularLooks {
    const val PREFIX = "Popular: "

    private fun fx(kind: EffectKind, intensity: Float = 0.5f) = ClipEffect(kind, intensity)

    val all: List<ClipPreset> = listOf(
        // Tributes, quotes, speeches, memories and spiritual or inspirational videos come first.
        ClipPreset(
            PREFIX + "Gold tribute",
            color = ColorAdjust(saturation = -0.85f, contrast = 0.3f, brightness = -0.05f, vignette = 0.7f, temperature = 0.2f),
            effects = listOf(fx(EffectKind.BLACK_WHITE, 1f), fx(EffectKind.VIGNETTE, 0.8f), fx(EffectKind.SOFT_GLOW, 0.25f), fx(EffectKind.GRAIN, 0.25f)),
            transition = Transition(TransitionKind.FADE_BLACK, 800_000),
        ),
        ClipPreset(
            PREFIX + "Quote calm",
            color = ColorAdjust(brightness = -0.1f, contrast = 0.1f, saturation = -0.3f, vignette = 0.4f),
            effects = listOf(fx(EffectKind.BLUR, 0.35f), fx(EffectKind.VIGNETTE, 0.5f)),
            transition = Transition(TransitionKind.FADE_BLACK, 1_200_000),
        ),
        ClipPreset(
            PREFIX + "Spiritual dawn",
            color = ColorAdjust(temperature = 0.3f, brightness = 0.05f, contrast = 0.1f, saturation = 0.05f, highlights = -0.1f),
            effects = listOf(fx(EffectKind.WARM, 0.5f), fx(EffectKind.SOFT_GLOW, 0.55f)),
            transition = Transition(TransitionKind.FADE_BLACK, 1_200_000),
        ),
        ClipPreset(
            PREFIX + "Sacred night",
            color = ColorAdjust(temperature = -0.2f, brightness = -0.12f, contrast = 0.2f, saturation = -0.1f, vignette = 0.55f),
            effects = listOf(fx(EffectKind.COOL, 0.4f), fx(EffectKind.SOFT_GLOW, 0.4f), fx(EffectKind.VIGNETTE, 0.6f)),
            transition = Transition(TransitionKind.FADE_BLACK, 1_200_000),
        ),
        ClipPreset(
            PREFIX + "Memories film",
            color = ColorAdjust(saturation = -0.2f, temperature = 0.25f, contrast = -0.05f, vignette = 0.3f),
            effects = listOf(fx(EffectKind.SEPIA, 0.4f), fx(EffectKind.GRAIN, 0.4f), fx(EffectKind.SOFT_GLOW, 0.2f)),
            transition = Transition(TransitionKind.FADE_BLACK, 800_000),
        ),
        ClipPreset(
            PREFIX + "Remembrance",
            color = ColorAdjust(saturation = -0.6f, contrast = 0.15f, brightness = -0.05f, vignette = 0.5f),
            effects = listOf(fx(EffectKind.FADE, 0.3f), fx(EffectKind.GRAIN, 0.3f)),
            transition = Transition(TransitionKind.FADE_BLACK, 1_200_000),
        ),
        ClipPreset(
            PREFIX + "Speech spotlight",
            color = ColorAdjust(contrast = 0.25f, brightness = -0.05f, vignette = 0.45f, saturation = -0.05f),
            effects = listOf(fx(EffectKind.VIGNETTE, 0.55f), fx(EffectKind.RELIGHT_FILL, 0.3f)),
        ),
        ClipPreset(
            PREFIX + "Inspirational rise",
            color = ColorAdjust(contrast = 0.25f, saturation = 0.15f, vibrance = 0.2f, temperature = 0.1f),
            effects = listOf(fx(EffectKind.TEAL_ORANGE, 0.5f), fx(EffectKind.ZOOM_PULSE, 0.2f), fx(EffectKind.SOFT_GLOW, 0.3f)),
            transition = Transition(TransitionKind.ZOOM_IN, 500_000),
        ),
        ClipPreset(
            PREFIX + "Cinematic teal & orange",
            color = ColorAdjust(contrast = 0.2f, saturation = 0.1f, vignette = 0.3f, shadows = -0.1f),
            effects = listOf(fx(EffectKind.TEAL_ORANGE, 0.6f), fx(EffectKind.GRAIN, 0.2f)),
        ),
        ClipPreset(
            PREFIX + "Documentary realism",
            color = ColorAdjust(contrast = 0.12f, saturation = -0.12f, vignette = 0.15f),
            effects = listOf(fx(EffectKind.GRAIN, 0.3f)),
        ),
        // High-energy styles for short social edits.
        ClipPreset(
            PREFIX + "Glitch hype",
            color = ColorAdjust(contrast = 0.3f, saturation = 0.25f),
            effects = listOf(fx(EffectKind.GLITCH, 0.5f), fx(EffectKind.RGB_SPLIT, 0.35f), fx(EffectKind.SHAKE, 0.25f)),
            transition = Transition(TransitionKind.GLITCH, 300_000),
        ),
        ClipPreset(
            PREFIX + "Velocity zoom",
            color = ColorAdjust(contrast = 0.25f, vibrance = 0.2f),
            effects = listOf(fx(EffectKind.ZOOM_PULSE, 0.55f), fx(EffectKind.ZOOM_BLUR, 0.4f), fx(EffectKind.MOTION_BLUR, 0.3f)),
            transition = Transition(TransitionKind.ZOOM_IN, 300_000),
        ),
    )

    fun isPopular(name: String) = name.startsWith(PREFIX)

    private val builtInNames = all.mapTo(HashSet()) { it.name }

    fun isBuiltIn(name: String) = name in builtInNames

    /** Average measurements of a few frames of the video, each 0..1 unless noted. */
    data class FrameStats(
        val saturation: Float,
        val contrast: Float,
        val brightness: Float,
        /** Red minus blue average, -1 (cold) to 1 (warm). */
        val warmth: Float,
        /** Centre brightness minus edge brightness; above 0.1 is a visible vignette. */
        val edgeDarkening: Float,
        /** Hard cuts per minute found by the scene scan, or 0 if not measured. */
        val cutsPerMinute: Float = 0f,
    )

    /** A look measured from [s] alone: what the phone can work out without any AI. */
    fun fromStats(name: String, s: FrameStats): ClipPreset {
        val effects = mutableListOf<ClipEffect>()
        val gray = s.saturation < 0.08f
        if (gray) effects += fx(EffectKind.BLACK_WHITE, 1f)
        if (s.edgeDarkening > 0.1f) effects += fx(EffectKind.VIGNETTE, (s.edgeDarkening * 3f).coerceIn(0.3f, 0.9f))
        if (s.contrast < 0.18f) effects += fx(EffectKind.GRAIN, 0.3f)
        if (s.cutsPerMinute > 40f) effects += fx(EffectKind.ZOOM_PULSE, 0.45f)
        val color = ColorAdjust(
            saturation = if (gray) 0f else ((s.saturation - 0.35f) * 1.2f).coerceIn(-0.5f, 0.5f),
            contrast = ((s.contrast - 0.22f) * 1.5f).coerceIn(-0.3f, 0.4f),
            brightness = ((s.brightness - 0.45f) * 0.5f).coerceIn(-0.2f, 0.2f),
            temperature = (s.warmth * 0.6f).coerceIn(-0.4f, 0.4f),
        )
        val transition = when {
            s.cutsPerMinute > 40f -> Transition(TransitionKind.ZOOM_IN, 300_000)
            s.cutsPerMinute in 1f..10f -> Transition(TransitionKind.FADE_BLACK, 800_000)
            else -> null
        }
        return ClipPreset(PREFIX + name.trim().removePrefix(PREFIX).take(40), color = color, effects = effects.ifEmpty { null }, transition = transition)
    }

    /** The words the analyser may use, so the AI only names things ITEdit has. */
    val effectNames: List<String> = EffectKind.entries.filter { it != EffectKind.CUSTOM }.map { it.name }
    val transitionNames: List<String> = TransitionKind.entries.filter { it != TransitionKind.GL }.map { it.name }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Turns an AI description (`{"name","color":{..},"effects":[{"kind","intensity"}],"transition"}`) into a preset.
     * Unknown effects or transitions are dropped and every number is clamped, so nothing invented can break a clip.
     * Returns null when nothing usable is left.
     */
    fun fromSpec(text: String): ClipPreset? = runCatching {
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val o = json.parseToJsonElement(clean).jsonObject
        val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "Custom look" }
        val c = o["color"] as? JsonObject
        fun num(k: String, lim: Float) = c?.get(k)?.jsonPrimitive?.floatOrNull?.coerceIn(-lim, lim) ?: 0f
        val color = c?.let {
            ColorAdjust(
                brightness = num("brightness", 0.3f), contrast = num("contrast", 0.5f), saturation = num("saturation", 1f),
                temperature = num("temperature", 0.5f), vignette = (it["vignette"]?.jsonPrimitive?.floatOrNull ?: 0f).coerceIn(0f, 1f),
                highlights = num("highlights", 0.5f), shadows = num("shadows", 0.5f),
            )
        }
        val effects = o["effects"]?.jsonArray.orEmpty().mapNotNull { e ->
            val eo = e as? JsonObject ?: return@mapNotNull null
            val kind = EffectKind.entries.firstOrNull { it.name.equals(eo["kind"]?.jsonPrimitive?.contentOrNull?.trim(), true) && it != EffectKind.CUSTOM }
                ?: return@mapNotNull null
            fx(kind, (eo["intensity"]?.jsonPrimitive?.floatOrNull ?: 0.5f).coerceIn(0.05f, 1f))
        }.distinctBy { it.kind }.take(5)
        val transition = o["transition"]?.jsonPrimitive?.contentOrNull?.let { t ->
            TransitionKind.entries.firstOrNull { it.name.equals(t.trim(), true) && it != TransitionKind.GL }
        }?.let { Transition(it, 500_000) }
        if (color == null && effects.isEmpty() && transition == null) null
        else ClipPreset(PREFIX + name.removePrefix(PREFIX).take(40), color = color, effects = effects.ifEmpty { null }, transition = transition)
    }.getOrNull()

    /** Things the AI says the video does that ITEdit cannot do yet (short plain phrases, at most 5). */
    fun missing(text: String): List<String> = runCatching {
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        json.parseToJsonElement(clean).jsonObject["missing"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.take(80)?.ifEmpty { null } }.distinct().take(5)
    }.getOrDefault(emptyList())
}
