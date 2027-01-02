package dev.itedit.core.project

import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind

/**
 * Builds a 9:16 template project from a look made by the Update button (see [PopularLooks]): a photo slot carrying the
 * look's grade, effects and transition, and two text placeholders. Same format as the catalog packs (LookTemplates in tests).
 */
object PopularTemplates {
    const val LENGTH_US = 8_000_000L
    const val PHOTO_ID = "photo"

    fun photoRef(bytes: Int) = MediaRef(
        PHOTO_ID, MediaKind.IMAGE, "Your photo.jpg", originalUri = "", bundledPath = "media/your-photo.jpg",
        sizeBytes = bytes.toLong(), durationUs = 0, width = 720, height = 1280,
    )

    const val MIN_SLOT_US = 300_000L
    const val MAX_SLOTS = 12

    /**
     * Photo-slot lengths that follow the reference video's scenes: a scene shorter than [MIN_SLOT_US] joins the one
     * before it, at most [MAX_SLOTS] are kept, and no scenes at all gives one slot of [LENGTH_US].
     */
    fun slotLengths(sceneLengthsUs: List<Long>): List<Long> {
        val out = ArrayList<Long>()
        for (l in sceneLengthsUs.filter { it > 0 }) {
            if (l < MIN_SLOT_US && out.isNotEmpty()) out[out.lastIndex] = out.last() + l else out += l
        }
        return out.take(MAX_SLOTS).ifEmpty { listOf(LENGTH_US) }
    }

    /**
     * [slotsUs] are the lengths of the photo slots in order (see [slotLengths]); [beatsUs] are beat times of the
     * reference music (from 0), marked on the ruler so the user's cuts snap to the same rhythm.
     */
    fun document(
        id: String, name: String, look: ClipPreset, photo: MediaRef,
        slotsUs: List<Long> = listOf(LENGTH_US), beatsUs: List<Long> = emptyList(),
    ): ProjectDocument {
        val total = slotsUs.sum()
        var at = 0L
        val clips = slotsUs.mapIndexed { i, len ->
            Clip(
                "photo-clip-$i", PHOTO_ID, at, 0, len, props = ClipProps(fit = Fit.FILL),
                color = look.color ?: dev.itedit.core.timeline.ColorAdjust(), effects = look.effects.orEmpty(),
                transitionOut = look.transition,
            ).also { at += len }
        }
        var doc = ProjectDocument(
            id = "tpl-$id", name = name, createdAtMs = 0, modifiedAtMs = 0, outputAspect = "PORTRAIT_9_16",
            media = listOf(photo),
            timeline = Timeline(
                tracks = listOf(
                    Track("v1", TrackKind.VIDEO, clips),
                    Track("a1", TrackKind.AUDIO), Track("s1", TrackKind.SUBTITLE),
                ),
            ),
        )
        var n = 0
        val texts = listOf(
            TitleStyle(text = "اكتب هنا", fontFamily = "Amiri", sizeFraction = 0.05f, color = 0xFFFFFFFF.toInt(), animIn = TitleAnim.FADE, animOut = TitleAnim.FADE) to 0.5f,
            TitleStyle(text = "Write here", fontFamily = "Montserrat", sizeFraction = 0.025f, color = 0xFFE0E0E0.toInt(), animIn = TitleAnim.FADE, animOut = TitleAnim.FADE) to 0.66f,
        )
        for ((i, t) in texts.withIndex()) {
            doc = Titles.add(doc, 400_000L * (i + 1), t.first, { "$id-${n++}" }, durationUs = (total - 400_000L * (i + 1)).coerceAtLeast(500_000L), props = ClipProps(y = Animated(t.second))).first
        }
        if (beatsUs.isNotEmpty()) {
            var m = 0
            doc = doc.copy(timeline = Beats.setMarkers(doc.timeline, 0, total, beatsUs.filter { it < total }, { "$id-beat-${m++}" }))
        }
        return doc
    }
}
