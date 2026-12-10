package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlinx.serialization.Serializable

@Serializable
enum class TitleAlign { LEFT, CENTER, RIGHT }

/** Entrance/exit animations for titles (P2-09). Our own curves. */
@Serializable
enum class TitleAnim(val label: String) {
    NONE("None"), FADE("Fade"), POP("Pop"), SLIDE_UP("Slide up"), SLIDE_LEFT("Slide left"),
    ZOOM("Zoom"), TYPEWRITER("Typewriter"),
}

/** Shapes a title can carry as extra layers (P2-20). */
@Serializable
enum class TitleShape(val label: String) { NONE("Text"), BAR("Bar"), BOX("Box"), CIRCLE("Circle") }

/**
 * An extra layer inside a title (P2-20): more text (emoji work as icons) or a shape, drawn behind the main text,
 * moved with the title. Offsets are fractions of the frame (x right, y down) from the title's center.
 */
@Serializable
data class TitleBlock(
    val text: String = "",
    val shape: TitleShape = TitleShape.NONE,
    val color: Int = 0xFFFFFFFF.toInt(),
    val sizeFraction: Float = 0.05f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0.1f,
)

/**
 * A text title's content and look. Position, scale, rotation and opacity are the clip's [ClipProps] (keyframable,
 * draggable on the preview); this holds everything else.
 */
@Serializable
data class TitleStyle(
    val text: String = "Title",
    /** Font from the font library; null means the system sans-serif bold. */
    val fontKey: String? = null,
    /** Text height as a fraction of the frame height. */
    val sizeFraction: Float = 0.08f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val outlineColor: Int = 0xFF000000.toInt(),
    val outlineFraction: Float = 0f,
    val shadow: Boolean = true,
    /** Background box color, or null for none. */
    val boxColor: Int? = null,
    val align: TitleAlign = TitleAlign.CENTER,
    val animIn: TitleAnim = TitleAnim.FADE,
    val animOut: TitleAnim = TitleAnim.FADE,
    val animDurationUs: Long = 400_000,
    /** Extra text and shape layers (P2-20), drawn behind the main text in list order. */
    val blocks: List<TitleBlock> = emptyList(),
) {
    companion object {
        val COLORS = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFE14D, 0xFFFF6B6B, 0xFF4DD2FF, 0xFF7CF29C, 0xFFB388FF).map { it.toInt() }
        val BOXES = listOf(null, 0x99000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFE14D.toInt())
        val SIZES = listOf(0.05f, 0.08f, 0.12f, 0.18f)

        /** Ready-made looks, like the template rows in leading editors. */
        val PRESETS = listOf(
            "Classic" to TitleStyle(),
            "Bold outline" to TitleStyle(outlineFraction = 0.006f, shadow = false, animIn = TitleAnim.POP),
            "Boxed" to TitleStyle(boxColor = 0x99000000.toInt(), shadow = false, animIn = TitleAnim.SLIDE_UP, animOut = TitleAnim.SLIDE_UP),
            "Sticker" to TitleStyle(color = 0xFF000000.toInt(), boxColor = 0xFFFFE14D.toInt(), shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.ZOOM),
            "Typewriter" to TitleStyle(sizeFraction = 0.06f, animIn = TitleAnim.TYPEWRITER, animOut = TitleAnim.FADE),
            "Big" to TitleStyle(sizeFraction = 0.16f, outlineFraction = 0.004f, animIn = TitleAnim.ZOOM),
            "Lower third" to TitleStyle(
                sizeFraction = 0.06f, align = TitleAlign.LEFT, shadow = false, animIn = TitleAnim.SLIDE_UP,
                blocks = listOf(
                    TitleBlock(shape = TitleShape.BAR, color = 0xFFFFE14D.toInt(), sizeFraction = 0.012f, offsetY = 0.05f),
                    TitleBlock(text = "Subtitle", sizeFraction = 0.035f, offsetY = 0.09f),
                ),
            ),
            "Badge" to TitleStyle(
                color = 0xFF000000.toInt(), sizeFraction = 0.06f, shadow = false, animIn = TitleAnim.POP,
                blocks = listOf(TitleBlock(shape = TitleShape.CIRCLE, color = 0xFFFFE14D.toInt(), sizeFraction = 0.22f, offsetY = 0f)),
            ),
        )
    }
}

/** How a title looks at one moment of its animation: multipliers and offsets on top of the clip props. */
data class TitleFrame(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    /** Offset in frame widths / heights. */
    val dx: Float = 0f,
    val dy: Float = 0f,
    /** Fraction of characters shown (typewriter). */
    val chars: Float = 1f,
)

object TitleAnimation {
    /** Frame at [localUs] into a title of [durationUs]. In and out each take [TitleStyle.animDurationUs], capped to half the clip. */
    fun frame(style: TitleStyle, localUs: Long, durationUs: Long): TitleFrame {
        val d = minOf(style.animDurationUs, durationUs / 2).coerceAtLeast(1)
        return when {
            localUs < d -> shape(style.animIn, localUs.toFloat() / d)
            localUs > durationUs - d -> shape(style.animOut, (durationUs - localUs).coerceAtLeast(0).toFloat() / d)
            else -> TitleFrame()
        }
    }

    /** [p] goes 0 (hidden) to 1 (settled); out-animations play it backwards. */
    fun shape(anim: TitleAnim, p: Float): TitleFrame {
        val x = p.coerceIn(0f, 1f)
        val ease = 1f - (1f - x) * (1f - x) * (1f - x)
        return when (anim) {
            TitleAnim.NONE -> TitleFrame()
            TitleAnim.FADE -> TitleFrame(alpha = x)
            TitleAnim.POP -> TitleFrame(alpha = minOf(1f, x * 3f), scale = backOut(x))
            TitleAnim.SLIDE_UP -> TitleFrame(alpha = x, dy = (1f - ease) * 0.15f)
            TitleAnim.SLIDE_LEFT -> TitleFrame(alpha = x, dx = (1f - ease) * 0.3f)
            TitleAnim.ZOOM -> TitleFrame(alpha = x, scale = 0.4f + 0.6f * ease)
            TitleAnim.TYPEWRITER -> TitleFrame(chars = x)
        }
    }

    /** Overshooting ease-out: 0 to about 1.1 and back to 1. */
    private fun backOut(x: Float): Float {
        val c = 1.70158f
        val t = x - 1f
        return 1f + (c + 1f) * t * t * t + c * t * t
    }
}

/** Title clips on TEXT tracks, keyed like captions so every timeline edit carries them along. */
object Titles {
    const val DEFAULT_DURATION_US = 3_000_000L

    fun isTitle(clip: Clip) = clip.mediaId.startsWith(ProjectDocument.TITLE_MEDIA_PREFIX)

    fun style(doc: ProjectDocument, clip: Clip): TitleStyle = doc.titles[clip.mediaId] ?: TitleStyle()

    /**
     * Adds a title at [atUs] on the first text track with room (trying [trackId] first), else a new text track on
     * top. Returns doc and clip id.
     */
    fun add(doc: ProjectDocument, atUs: Long, style: TitleStyle, newId: () -> String, trackId: String? = null): Pair<ProjectDocument, String> {
        val start = doc.timeline.frameRate.snap(atUs.coerceAtLeast(0))
        val clipId = newId()
        val mediaId = ProjectDocument.TITLE_MEDIA_PREFIX + newId()
        val clip = Clip(clipId, mediaId, start, 0, DEFAULT_DURATION_US, props = ClipProps())
        val tracks = doc.timeline.tracks
        val index = tracks.preferredIndex(trackId) { t ->
            t.kind == TrackKind.TEXT && !t.locked && t.clips.none { it.startUs < clip.endUs && clip.startUs < it.endUs }
        }
        val next = if (index >= 0) {
            tracks.mapIndexed { i, t -> if (i == index) t.copy(clips = t.clips + clip) else t }
        } else {
            val n = tracks.count { it.kind == TrackKind.TEXT } + 1
            tracks + Track("t$n-${clipId.take(6)}", TrackKind.TEXT, listOf(clip))
        }
        return doc.copy(timeline = doc.timeline.copy(tracks = next), titles = doc.titles + (mediaId to style)) to clipId
    }

    /** Sets a title's text and look. A clip sharing its style (after split or duplicate) gets its own copy. */
    fun set(doc: ProjectDocument, clipId: String, style: TitleStyle, newId: () -> String): ProjectDocument {
        val clips = doc.timeline.tracks.flatMap { it.clips }
        val clip = clips.firstOrNull { it.id == clipId && isTitle(it) } ?: throw EditException("Not a title")
        val track = doc.timeline.tracks.first { t -> t.clips.any { it.id == clipId } }
        if (track.locked) throw EditException("Track ${track.id} is locked")
        if (clips.count { it.mediaId == clip.mediaId } <= 1) return doc.copy(titles = doc.titles + (clip.mediaId to style))
        val mediaId = ProjectDocument.TITLE_MEDIA_PREFIX + newId()
        val timeline = doc.timeline.copy(
            tracks = doc.timeline.tracks.map { t ->
                t.copy(clips = t.clips.map { if (it.id == clipId) it.copy(mediaId = mediaId) else it })
            },
        )
        return doc.copy(timeline = timeline, titles = doc.titles + (mediaId to style))
    }

    /** Every visible title, bottom track first, for the renderer. */
    fun layers(doc: ProjectDocument): List<TitleLayer> =
        doc.timeline.tracks.filter { it.kind == TrackKind.TEXT && !it.muted }.flatMap { t ->
            t.sortedClips.filter(::isTitle).map { TitleLayer(it.startUs, it.durationUs, it.sourceStartUs, it.props, style(doc, it)) }
        }

    /** Drops styles no clip uses any more (after deletes). */
    fun prune(doc: ProjectDocument): ProjectDocument {
        val used = doc.timeline.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.mediaId } }
        return if (doc.titles.keys.all { it in used }) doc else doc.copy(titles = doc.titles.filterKeys { it in used })
    }
}

/** One title to draw: its timeline span, keyframed props (in source time) and look. */
data class TitleLayer(
    val startUs: Long,
    val durationUs: Long,
    val sourceStartUs: Long,
    val props: ClipProps,
    val style: TitleStyle,
) {
    fun isActive(timeUs: Long) = timeUs >= startUs && timeUs < startUs + durationUs

    /** Source time for keyframes at timeline [timeUs] (titles have no speed). */
    fun sourceAt(timeUs: Long) = sourceStartUs + (timeUs - startUs).coerceIn(0, durationUs)
}
