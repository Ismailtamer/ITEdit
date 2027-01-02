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
    SLIDE_DOWN("Slide down"), SLIDE_RIGHT("Slide right"), DROP("Drop"), SPIN("Spin"), STRETCH("Stretch"),
}

/** Shapes a title can carry as extra layers (P2-20). */
@Serializable
enum class TitleShape(val label: String) {
    NONE("Text"), BAR("Bar"), BOX("Box"), CIRCLE("Circle"),
    /** Border around the whole frame (brand kit frames): [TitleBlock.sizeFraction] thick, [TitleBlock.extent] in from the edges. */
    FRAME("Frame"),
    /** Horizontal line across the frame (brand kit lines): [TitleBlock.extent] of the frame width long. */
    LINE("Line"),
}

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
    /** Font of a text layer; null = the title's font. */
    val fontKey: String? = null,
    /** With a Behind subject on the title: this layer stays in front of the object instead of going behind it. */
    val inFront: Boolean = false,
    /** Drawn over the main text instead of under it (a script word crossing a big word). */
    val aboveText: Boolean = false,
    /** FRAME: gap from the frame edges as a fraction of the frame height. LINE: length as a fraction of the frame width. */
    val extent: Float = 0.8f,
)

/**
 * A text title's content and look. Position, scale, rotation and opacity are the clip's [ClipProps] (keyframable,
 * draggable on the preview); this holds everything else.
 */
@Serializable
data class TitleStyle(
    val text: String = "Title",
    /** Faded stand-in shown, in the chosen style, while [text] is empty (a new title); never exported as real text. */
    val hint: String = "",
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
    /** How far the animation moves, scales and spins: 1 = as designed, 0 = barely, 2 = double. */
    val animStrength: Float = 1f,
    /** Extra text and shape layers (P2-20), drawn behind the main text in list order. */
    val blocks: List<TitleBlock> = emptyList(),
    // Text panel (P3-06a). Sizes below are fractions of the text size unless noted.
    /** Background corner radius and padding around the text. */
    val boxRadius: Float = 0.35f,
    val boxPadX: Float = 0.35f,
    val boxPadY: Float = 0.21f,
    /** Shadow color (alpha = opacity); blur and offsets are fractions of the frame height. */
    val shadowColor: Int = 0xA0000000.toInt(),
    val shadowBlur: Float = 0.006f,
    val shadowDx: Float = 0f,
    val shadowDy: Float = 0.004f,
    /** Extra space between letters in ems, and line height as a multiple of normal. */
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val uppercase: Boolean = false,
    /** Bottom color of a top-to-bottom text gradient, or null for a flat fill. */
    val gradientColor: Int? = null,
    /** Soft neon glow behind the letters, or null for none. */
    val glowColor: Int? = null,
    // Logo layers (P3-08a). With [logo] set the title draws that brand-kit image instead of text, [sizeFraction]
    // tall, on the background box (the "plate") when [boxColor] is set.
    /** Brand-kit logo key, or null for a text title. */
    val logo: String? = null,
    /** Logo width / height. */
    val logoAspect: Float = 1f,
    /** Where the logo sits; null = wherever it was dragged. */
    val logoSpot: LogoSpot? = null,
    /** Gap from the frame edges, as a fraction of the frame height. */
    val logoMargin: Float = 0.04f,
    /** Optional movement of a logo that has a spot: drifting around it or touring the corners. */
    val logoMotion: LogoMotion? = null,
    /** Whole-layer opacity, on top of the clip's keyframed opacity. */
    val opacity: Float = 1f,
    // Catalog stickers (P3-06e): a downloaded picture or Lottie animation drawn like a logo (same size, plate,
    // opacity and spot fields). Key is `<source>/<path>` from [ElementCatalog].
    /** Audio visualizer settings; with this set the layer draws the spectrum of that audio instead of text. */
    val viz: VizStyle? = null,
    /** Catalog sticker key, or null. */
    val sticker: String? = null,
    /** Paint a one-colour icon in [color] instead of its own colours. */
    val stickerTint: Boolean = false,
    /** Special effects tab: outline reveal, camera move, glitter/shimmer/glow (null = none). */
    val fx: TextFx? = null,
    /** Hide the letters wherever a picture element is, so it stands in front of them (null = text on top as usual). */
    val behind: BehindSubject? = null,
    /** Full-frame particle field (gold dust, snow, embers) drawn instead of text; null = a normal layer. */
    val particles: Particles? = null,
    /** Google Fonts family a template wants when [fontKey] is null; the app fetches it on import. Never drawn by itself. */
    val fontFamily: String? = null,
) {
    val isLogo: Boolean get() = logo != null

    /** A picture layer (brand logo or catalog sticker) rather than text. */
    val isPicture: Boolean get() = logo != null || sticker != null

    /** The words as drawn. */
    val isHint: Boolean get() = text.isBlank() && hint.isNotBlank()
    val shownText: String get() = (if (isHint) hint else text).let { if (uppercase) it.uppercase() else it }

    /** Every font the title uses, its own and its text layers'. */
    val fontKeys: Set<String> get() = (listOfNotNull(fontKey) + blocks.mapNotNull { it.fontKey }).toSet()

    /** Whether some of the title stays in front of the object it goes behind (see [BehindSubject.mainInFront], [TitleBlock.inFront]). */
    val splitsBehind: Boolean get() = behind?.mode == BehindMode.HIDE && (behind.mainInFront || blocks.any { it.inFront })

    /**
     * [look]'s colors, outline, shadow, background, glow and type styling on this title. Keeps the words, font,
     * size, alignment, line spacing, animations and extra layers.
     */
    fun withLook(look: TitleStyle): TitleStyle = look.copy(
        text = text, hint = hint, fontKey = fontKey, sizeFraction = sizeFraction, align = align, lineSpacing = lineSpacing,
        animIn = animIn, animOut = animOut, animDurationUs = animDurationUs, animStrength = animStrength, blocks = blocks,
        logo = logo, logoAspect = logoAspect, logoSpot = logoSpot, logoMargin = logoMargin, logoMotion = logoMotion,
        sticker = sticker, stickerTint = stickerTint, viz = viz, fx = fx, behind = behind, particles = particles, fontFamily = fontFamily,
    )

    companion object {
        val COLORS = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFE14D, 0xFFFF6B6B, 0xFF4DD2FF, 0xFF7CF29C, 0xFFB388FF).map { it.toInt() }

        /** Swatch row of the text panel's color tab: neutrals, then the hue wheel, then soft tones. */
        val PALETTE = listOf(
            0xFFFFFFFF, 0xFFD9D9D9, 0xFF9E9E9E, 0xFF5C5C5C, 0xFF000000,
            0xFFFF3B30, 0xFFFF6B6B, 0xFFFF9500, 0xFFFFCC00, 0xFFFFE14D, 0xFFC6F432, 0xFF34C759, 0xFF7CF29C,
            0xFF00C7BE, 0xFF4DD2FF, 0xFF0A84FF, 0xFF3D5AFE, 0xFF5E5CE6, 0xFFB388FF, 0xFFBF5AF2, 0xFFFF2D92,
            0xFFFFB3C7, 0xFFFFD8A8, 0xFFFFF3B0, 0xFFB8F2D0, 0xFFB3E5FC, 0xFFD7C4FF, 0xFF8D6E63, 0xFF3E2723,
        ).map { it.toInt() }

        /** [color] with its alpha set to [opacity] (0..1). */
        fun withOpacity(color: Int, opacity: Float): Int = (color and 0x00FFFFFF) or ((opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24)

        fun opacity(color: Int): Float = (color ushr 24) / 255f

        /** Quick looks shown as live "T" thumbnails at the top of the text panel; each keeps the words and font. */
        val LOOKS: List<Pair<String, TitleStyle>> = run {
            val white = 0xFFFFFFFF.toInt()
            val black = 0xFF000000.toInt()
            val yellow = 0xFFFFE14D.toInt()
            listOf(
                "Plain" to TitleStyle(shadow = false, animIn = TitleAnim.NONE, animOut = TitleAnim.NONE),
                "Soft shadow" to TitleStyle(),
                "Outline" to TitleStyle(outlineFraction = 0.005f, shadow = false),
                "Thick outline" to TitleStyle(outlineFraction = 0.01f, shadow = false, bold = true),
                "Red outline" to TitleStyle(outlineColor = 0xFFFF3B30.toInt(), outlineFraction = 0.006f, shadow = false),
                "Yellow" to TitleStyle(color = yellow, outlineFraction = 0.005f, shadow = false),
                "Blue pop" to TitleStyle(color = 0xFF4DD2FF.toInt(), outlineColor = 0xFF0A2A6B.toInt(), outlineFraction = 0.006f),
                "Mint" to TitleStyle(color = 0xFF7CF29C.toInt(), outlineColor = 0xFF0B3D20.toInt(), outlineFraction = 0.006f),
                "Black box" to TitleStyle(boxColor = 0xCC000000.toInt(), shadow = false, boxRadius = 0.12f),
                "White box" to TitleStyle(color = black, boxColor = white, shadow = false, boxRadius = 0.12f),
                "Yellow box" to TitleStyle(color = black, boxColor = yellow, shadow = false, boxRadius = 0.3f),
                "Pill" to TitleStyle(boxColor = 0xFFFF2D92.toInt(), shadow = false, boxRadius = 1f, boxPadX = 0.6f),
                "Glass" to TitleStyle(boxColor = 0x55FFFFFF, shadow = false, boxRadius = 0.4f),
                "Neon" to TitleStyle(color = white, glowColor = 0xFFFF2D92.toInt(), shadow = false),
                "Cyan glow" to TitleStyle(color = 0xFFE0FFFF.toInt(), glowColor = 0xFF00E5FF.toInt(), shadow = false),
                "Sunset" to TitleStyle(color = yellow, gradientColor = 0xFFFF3B30.toInt(), outlineFraction = 0.004f, shadow = false),
                "Ocean" to TitleStyle(color = 0xFFB3E5FC.toInt(), gradientColor = 0xFF3D5AFE.toInt(), shadow = false),
                "Hard shadow" to TitleStyle(shadowColor = black, shadowBlur = 0f, shadowDx = 0.006f, shadowDy = 0.006f, bold = true),
                "Retro" to TitleStyle(color = yellow, shadowColor = 0xFFFF3B30.toInt(), shadowBlur = 0f, shadowDx = 0.006f, shadowDy = 0.006f, uppercase = true),
                "Spaced caps" to TitleStyle(uppercase = true, letterSpacing = 0.25f, shadow = false),
            )
        }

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
    /** Degrees added to the clip rotation. */
    val rotation: Float = 0f,
    /** Extra horizontal stretch on top of [scale]. */
    val scaleX: Float = 1f,
)

object TitleAnimation {
    /** Frame at [localUs] into a title of [durationUs]. In and out each take [TitleStyle.animDurationUs], capped to half the clip. */
    fun frame(style: TitleStyle, localUs: Long, durationUs: Long): TitleFrame {
        val d = minOf(style.animDurationUs, durationUs / 2).coerceAtLeast(1)
        return when {
            localUs < d -> shape(style.animIn, localUs.toFloat() / d)
            localUs > durationUs - d -> shape(style.animOut, (durationUs - localUs).coerceAtLeast(0).toFloat() / d)
            else -> TitleFrame()
        }.strengthened(style.animStrength)
    }

    /** Scales how far the frame departs from the settled title; fades and typewriter timing are unchanged. */
    private fun TitleFrame.strengthened(k: Float): TitleFrame =
        if (k == 1f) this else copy(
            scale = (1f + (scale - 1f) * k).coerceAtLeast(0.02f), scaleX = (1f + (scaleX - 1f) * k).coerceAtLeast(0.02f),
            dx = dx * k, dy = dy * k, rotation = rotation * k,
        )

    /** [p] goes 0 (hidden) to 1 (settled); out-animations play it backwards. */
    fun shape(anim: TitleAnim, p: Float): TitleFrame {
        val x = p.coerceIn(0f, 1f)
        if (x >= 1f) return TitleFrame()
        val ease = 1f - (1f - x) * (1f - x) * (1f - x)
        return when (anim) {
            TitleAnim.NONE -> TitleFrame()
            TitleAnim.FADE -> TitleFrame(alpha = x)
            TitleAnim.POP -> TitleFrame(alpha = minOf(1f, x * 3f), scale = backOut(x))
            TitleAnim.SLIDE_UP -> TitleFrame(alpha = x, dy = (1f - ease) * 0.15f)
            TitleAnim.SLIDE_LEFT -> TitleFrame(alpha = x, dx = (1f - ease) * 0.3f)
            TitleAnim.ZOOM -> TitleFrame(alpha = x, scale = 0.4f + 0.6f * ease)
            TitleAnim.TYPEWRITER -> TitleFrame(chars = x)
            TitleAnim.SLIDE_DOWN -> TitleFrame(alpha = x, dy = -(1f - ease) * 0.15f)
            TitleAnim.SLIDE_RIGHT -> TitleFrame(alpha = x, dx = -(1f - ease) * 0.3f)
            TitleAnim.DROP -> TitleFrame(alpha = minOf(1f, x * 2f), dy = -(1f - bounceOut(x)) * 0.3f)
            TitleAnim.SPIN -> TitleFrame(alpha = x, scale = 0.3f + 0.7f * ease, rotation = (1f - ease) * -180f)
            TitleAnim.STRETCH -> TitleFrame(alpha = x, scaleX = 0.05f + 0.95f * backOut(x))
        }
    }

    /** Lands and bounces twice, ending at 1. */
    private fun bounceOut(x: Float): Float {
        val n = 7.5625f
        return when {
            x < 1f / 2.75f -> n * x * x
            x < 2f / 2.75f -> { val t = x - 1.5f / 2.75f; n * t * t + 0.75f }
            x < 2.5f / 2.75f -> { val t = x - 2.25f / 2.75f; n * t * t + 0.9375f }
            else -> { val t = x - 2.625f / 2.75f; n * t * t + 0.984375f }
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
    fun add(
        doc: ProjectDocument,
        atUs: Long,
        style: TitleStyle,
        newId: () -> String,
        trackId: String? = null,
        durationUs: Long = DEFAULT_DURATION_US,
        props: ClipProps = ClipProps(),
    ): Pair<ProjectDocument, String> {
        val start = doc.timeline.frameRate.snap(atUs.coerceAtLeast(0))
        val clipId = newId()
        val mediaId = ProjectDocument.TITLE_MEDIA_PREFIX + newId()
        val clip = Clip(clipId, mediaId, start, 0, durationUs.coerceAtLeast(doc.timeline.frameRate.frameDurationUs), props = props)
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
            t.sortedClips.filter(::isTitle).map { TitleLayer(it.startUs, it.durationUs, it.sourceStartUs, it.props, style(doc, it), it.id) }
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
    /** The clip this layer draws, so a tap on the preview can select it. */
    val clipId: String = "",
) {
    fun isActive(timeUs: Long) = timeUs >= startUs && timeUs < startUs + durationUs

    /** Source time for keyframes at timeline [timeUs] (titles have no speed). */
    fun sourceAt(timeUs: Long) = sourceStartUs + (timeUs - startUs).coerceIn(0, durationUs)
}
