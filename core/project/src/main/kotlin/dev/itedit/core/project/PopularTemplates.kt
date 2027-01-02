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

    fun document(id: String, name: String, look: ClipPreset, photo: MediaRef): ProjectDocument {
        var doc = ProjectDocument(
            id = "tpl-$id", name = name, createdAtMs = 0, modifiedAtMs = 0, outputAspect = "PORTRAIT_9_16",
            media = listOf(photo),
            timeline = Timeline(
                tracks = listOf(
                    Track("v1", TrackKind.VIDEO, listOf(Clip(
                        "photo-clip", PHOTO_ID, 0, 0, LENGTH_US, props = ClipProps(fit = Fit.FILL),
                        color = look.color ?: dev.itedit.core.timeline.ColorAdjust(), effects = look.effects.orEmpty(), transitionOut = look.transition,
                    ))),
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
            doc = Titles.add(doc, 400_000L * (i + 1), t.first, { "$id-${n++}" }, durationUs = LENGTH_US - 400_000L * (i + 1), props = ClipProps(y = Animated(t.second))).first
        }
        return doc
    }
}
