package dev.itedit.core.project

import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.ChromaKey
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Transition
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A reusable clip look (P2-14): any of color grade, effect stack, mask, green screen, audio finish, speed and
 * outgoing transition. Null parts are left alone when applied. Stored as small JSON files.
 */
@Serializable
data class ClipPreset(
    val name: String,
    val color: ColorAdjust? = null,
    val effects: List<ClipEffect>? = null,
    val mask: Mask? = null,
    val chromaKey: ChromaKey? = null,
    val audio: AudioFx? = null,
    val speed: Speed? = null,
    val transition: Transition? = null,
    /** Title look (P2-20): everything but the words; applied to title clips only. */
    val title: TitleStyle? = null,
    /** Caption look (track style), applied to the caption track being edited. */
    val subtitle: SubtitleStyle? = null,
    val version: Int = 1,
) {
    /** Short list of what the preset carries, for the list row. */
    val summary: String
        get() = listOfNotNull(
            color?.let { "color" }, effects?.let { "${it.size} effects" }, mask?.let { "mask" },
            chromaKey?.let { "green screen" }, audio?.let { "audio" }, speed?.let { "speed" }, transition?.let { "transition" }, title?.let { "title style" }, subtitle?.let { "caption style" },
        ).joinToString(", ").ifEmpty { "empty" }
}

enum class PresetPart { COLOR, EFFECTS, MASK, CHROMA, AUDIO, SPEED, TRANSITION }

object Presets {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** The parts of [clip] that differ from a fresh clip; what "Save as preset" offers by default. */
    fun partsOf(clip: Clip): Set<PresetPart> = buildSet {
        if (!clip.color.isIdentity) add(PresetPart.COLOR)
        if (clip.effects.isNotEmpty()) add(PresetPart.EFFECTS)
        if (clip.mask != null) add(PresetPart.MASK)
        if (clip.chromaKey != null) add(PresetPart.CHROMA)
        if (!clip.audio.isNeutral) add(PresetPart.AUDIO)
        if (clip.speed != Speed()) add(PresetPart.SPEED)
        if (clip.transitionOut != null) add(PresetPart.TRANSITION)
    }

    fun capture(name: String, clip: Clip, parts: Set<PresetPart> = partsOf(clip)): ClipPreset = ClipPreset(
        name = name.trim().ifEmpty { "Preset" },
        color = clip.color.takeIf { PresetPart.COLOR in parts },
        effects = clip.effects.takeIf { PresetPart.EFFECTS in parts },
        mask = clip.mask.takeIf { PresetPart.MASK in parts },
        chromaKey = clip.chromaKey.takeIf { PresetPart.CHROMA in parts },
        audio = clip.audio.takeIf { PresetPart.AUDIO in parts },
        speed = clip.speed.takeIf { PresetPart.SPEED in parts },
        transition = clip.transitionOut.takeIf { PresetPart.TRANSITION in parts },
    )

    /** Applies [preset] to each clip in [clipIds], skipping locked tracks' clips; one combined edit. */
    fun apply(timeline: Timeline, clipIds: List<String>, preset: ClipPreset): Timeline = clipIds.fold(timeline) { t, id ->
        try {
            applyOne(t, id, preset)
        } catch (e: EditException) {
            if (clipIds.size == 1) throw e else t
        }
    }

    private fun applyOne(timeline: Timeline, id: String, p: ClipPreset): Timeline {
        var t = timeline
        p.color?.let { t = Edits.setColor(t, id, it) }
        p.effects?.let { t = Edits.setEffects(t, id, it) }
        p.mask?.let { t = Edits.setMask(t, id, it) }
        p.chromaKey?.let { t = Edits.setChromaKey(t, id, it) }
        p.audio?.let { t = Edits.setAudioFx(t, id, it) }
        p.speed?.let { t = Edits.setSpeed(t, id, it) }
        p.transition?.let { tr -> if (Edits.nextAdjacent(t, id) != null) t = Edits.setTransition(t, id, tr) }
        return t
    }

    /** A title-style preset: [style] without its words. */
    fun captureTitle(name: String, style: TitleStyle): ClipPreset =
        ClipPreset(name = name.trim().ifEmpty { "Title style" }, title = style.copy(text = ""))

    fun captureCaption(name: String, style: SubtitleStyle): ClipPreset =
        ClipPreset(name = name.trim().ifEmpty { "Caption style" }, subtitle = style.copy(presetId = null))

    /** [preset]'s title look on [current], keeping the words. */
    fun titleStyle(current: TitleStyle, preset: ClipPreset): TitleStyle = preset.title?.copy(text = current.text) ?: current

    fun encode(preset: ClipPreset): String = json.encodeToString(ClipPreset.serializer(), preset)

    /** Parses a preset file; throws [IllegalArgumentException] with a plain reason when it isn't one. */
    fun decode(text: String): ClipPreset = try {
        json.decodeFromString(ClipPreset.serializer(), text)
    } catch (e: kotlinx.serialization.SerializationException) {
        throw IllegalArgumentException("Not an ITEdit preset file", e)
    }
}
