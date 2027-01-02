package dev.itedit.core.project

import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Keyframe
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.TrackKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** Where a logo sits in the frame (P3-08a): the usual 3 x 3 grid. */
@Serializable
enum class LogoSpot(val label: String, val col: Int, val row: Int) {
    TOP_LEFT("Top left", 0, 0), TOP("Top", 1, 0), TOP_RIGHT("Top right", 2, 0),
    LEFT("Left", 0, 1), CENTER("Center", 1, 1), RIGHT("Right", 2, 1),
    BOTTOM_LEFT("Bottom left", 0, 2), BOTTOM("Bottom", 1, 2), BOTTOM_RIGHT("Bottom right", 2, 2),
}

/** How a logo moves about the frame (P3-08d), as keyframes on its x/y. */
@Serializable
enum class LogoMotion(val label: String) { DRIFT("Drift"), CORNERS("Tour corners") }

/** A saved logo: its image file key and the look it lands with (size, plate, opacity, spot, animation). */
@Serializable
data class BrandLogo(val key: String, val name: String, val style: TitleStyle)

/** The brand kit (P3-08a), shared by every project: logos and brand colors (ARGB). */
@Serializable
data class BrandKit(
    val logos: List<BrandLogo> = emptyList(),
    val colors: List<Int> = emptyList(),
    val version: Int = 1,
    /** Branding/credit video or image kept in the kit (file name in files/brand), added as intro or outro. */
    val credit: BrandCredit? = null,
    /** Frames and lines (borders, dividers) in brand colors, added to any project as a title layer. */
    val frames: List<BrandFrame> = emptyList(),
)

enum class FrameKind(val label: String) { FRAME("Frame"), DOUBLE("Double frame"), LINE("Line") }

/**
 * A saved frame or line. [thickness] is a fraction of the frame height. [extent] is the gap from the edges as a
 * fraction of the frame height for frames, and the length as a fraction of the frame width for lines. [offsetY] is
 * a line's height in the frame (fraction of the frame height from the center, down is positive).
 */
@Serializable
data class BrandFrame(
    val id: String,
    val name: String,
    val kind: FrameKind = FrameKind.FRAME,
    val color: Int = 0xFFFFFFFF.toInt(),
    val thickness: Float = 0.008f,
    val extent: Float = 0.04f,
    val offsetY: Float = 0.4f,
)

@Serializable
data class BrandCredit(val file: String, val name: String)

object Branding {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(kit: BrandKit): String = json.encodeToString(BrandKit.serializer(), kit)
    fun decode(text: String): BrandKit = json.decodeFromString(BrandKit.serializer(), text)

    /** The look a newly imported logo gets: bottom right, small, no plate, fading in and out. */
    fun defaultStyle(key: String, aspect: Float) = TitleStyle(
        text = "", logo = key, logoAspect = aspect.coerceIn(0.05f, 20f), sizeFraction = 0.1f, shadow = false,
        logoSpot = LogoSpot.BOTTOM_RIGHT, animIn = TitleAnim.FADE, animOut = TitleAnim.FADE,
    )

    /**
     * Reads `#RGB`, `#RRGGBB` or `#AARRGGBB` (the `#` is optional), or `r, g, b` with 0..255 parts. Returns ARGB, or
     * null when it isn't a color.
     */
    fun parseColor(input: String): Int? {
        val s = input.trim()
        val parts = s.split(',', ' ').filter { it.isNotBlank() }
        if (parts.size == 3 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val (r, g, b) = parts.map { it.toInt() }
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val hex = s.removePrefix("#")
        if (hex.isEmpty() || hex.any { Character.digit(it, 16) < 0 }) return null
        return when (hex.length) {
            3 -> (0xFF000000.toInt()) or hex.map { c -> Character.digit(c, 16) * 17 }.fold(0) { acc, v -> (acc shl 8) or v }
            6 -> (0xFF000000.toInt()) or hex.toLong(16).toInt()
            8 -> hex.toLong(16).toInt()
            else -> null
        }
    }

    /** `#RRGGBB`, or `#AARRGGBB` when not opaque. */
    fun hex(color: Int): String =
        if (color ushr 24 == 0xFF) "#%06X".format(color and 0xFFFFFF) else "#%08X".format(color.toLong() and 0xFFFFFFFFL)

    /** "R, G, B" parts of [color]. */
    fun rgb(color: Int): String = "${(color shr 16) and 0xFF}, ${(color shr 8) and 0xFF}, ${color and 0xFF}"

    /** Width and height of the drawn logo (with its plate when it has one) in frame heights, at clip scale [scale]. */
    fun size(style: TitleStyle, scale: Float = 1f): Pair<Float, Float> {
        val h = style.sizeFraction
        val w = h * style.logoAspect
        if (style.boxColor == null) return w * scale to h * scale
        return (w + 2 * style.boxPadX * h) * scale to (h + 2 * style.boxPadY * h) * scale
    }

    /**
     * Clip x/y (frame center offsets in half-frame units, as the renderer uses them) that put the logo at its
     * [TitleStyle.logoSpot], [TitleStyle.logoMargin] from the edges, in a frame [frameAspect] (width / height) wide.
     * Null when the logo has no spot.
     */
    fun position(style: TitleStyle, frameAspect: Float, scale: Float = 1f): Pair<Float, Float>? {
        val spot = style.logoSpot ?: return null
        val (w, h) = size(style, scale)
        val m = style.logoMargin
        // Centers in frame-height units, x from 0 to frameAspect, y from 0 to 1.
        val cx = when (spot.col) { 0 -> m + w / 2; 1 -> frameAspect / 2; else -> frameAspect - m - w / 2 }
        val cy = when (spot.row) { 0 -> m + h / 2; 1 -> 0.5f; else -> 1f - m - h / 2 }
        return (2 * cx / frameAspect - 1) to (2 * cy - 1)
    }

    /** [props] with a fixed x/y at the logo's spot (keyframes on x/y are dropped: a spot is a fixed place). */
    fun placed(props: ClipProps, style: TitleStyle, frameAspect: Float, sourceStartUs: Long = 0, durationUs: Long = 0): ClipProps {
        val (x, y) = position(style, frameAspect, props.scale.value) ?: return props
        val motion = style.logoMotion
        if (motion == null || durationUs <= 0) return props.copy(x = Animated(x), y = Animated(y))
        val stops = motionStops(style, motion, frameAspect, props.scale.value, x to y)
        // One lap takes about 6 s (drift) or 12 s (corners); the layer keeps looping until it ends.
        val lap = if (motion == LogoMotion.DRIFT) 6_000_000L else 12_000_000L
        val segs = stops.size - 1
        val laps = (durationUs / lap).coerceAtLeast(1)
        val total = (laps * segs).toInt()
        val keys = (0..total).map { i ->
            val t = sourceStartUs + durationUs * i / total
            t to (if (i == total) stops.last() else stops[i % segs])
        }
        return props.copy(
            x = Animated(x, keys.map { (t, p) -> Keyframe(t, p.first) }),
            y = Animated(y, keys.map { (t, p) -> Keyframe(t, p.second) }),
        )
    }

    /** x/y stops of one lap, first = last = the logo's own spot. */
    private fun motionStops(style: TitleStyle, motion: LogoMotion, frameAspect: Float, scale: Float, home: Pair<Float, Float>): List<Pair<Float, Float>> =
        if (motion == LogoMotion.DRIFT) {
            // Nudge about 6% (6 to 12% half-frame units) toward the centre and back.
            fun nudge(v: Float) = if (kotlin.math.abs(v) < 0.01f) 0.06f else -kotlin.math.sign(v) * 0.12f
            val dx = nudge(home.first)
            val dy = nudge(home.second)
            listOf(home, (home.first + dx) to (home.second + dy), home)
        } else {
            val corners = listOf(LogoSpot.TOP_LEFT, LogoSpot.TOP_RIGHT, LogoSpot.BOTTOM_RIGHT, LogoSpot.BOTTOM_LEFT)
            val all = corners.map { c -> position(style.copy(logoSpot = c), frameAspect, scale)!! }
            val start = corners.indexOf(style.logoSpot).coerceAtLeast(0)
            // Begin at the logo's own corner (or the top left for a non-corner spot), go round, return.
            val ring = all.drop(start) + all.take(start)
            (if (style.logoSpot in corners) ring else listOf(home) + ring) + (if (style.logoSpot in corners) ring.first() else home)
        }

    /** True when [props] still sit at the spot [style] gives (so a new size or plate should move them along). */
    fun isAt(props: ClipProps, style: TitleStyle, frameAspect: Float): Boolean {
        val (x, y) = position(style, frameAspect, props.scale.value) ?: return false
        return !props.x.isAnimated && !props.y.isAnimated &&
            kotlin.math.abs(props.x.value - x) < 1e-3f && kotlin.math.abs(props.y.value - y) < 1e-3f
    }

    /**
     * Sets a title's look like [Titles.set]; for a logo that sits at its spot (or gets a new spot or margin) the clip
     * moves so the logo stays at that spot with its new size or plate. A logo dragged elsewhere stays put.
     */
    fun restyle(doc: ProjectDocument, clipId: String, style: TitleStyle, frameAspect: Float, newId: () -> String): ProjectDocument {
        val (_, clip) = doc.timeline.findClip(clipId)
        val old = Titles.style(doc, clip)
        val next = Titles.set(doc, clipId, style, newId)
        if (style.logoSpot == null) return next
        val follow = style.logoSpot != old.logoSpot || style.logoMargin != old.logoMargin || style.logoMotion != old.logoMotion || isAt(clip.props, old, frameAspect)
        if (!follow) return next
        val props = placed(clip.props, style, frameAspect, clip.sourceStartUs, clip.durationUs)
        return next.copy(
            timeline = next.timeline.copy(
                tracks = next.timeline.tracks.map { t -> t.copy(clips = t.clips.map { if (it.id == clipId) it.copy(props = props) else it }) },
            ),
        )
    }

    /**
     * Up to [count] main colors of an image, most common first, from ARGB [pixels]. Mostly transparent pixels are
     * skipped; near-identical shades are merged (each channel binned to 16 levels), so a logo gives its few real
     * brand colors.
     */
    fun palette(pixels: IntArray, count: Int = 6): List<Int> {
        val bins = HashMap<Int, LongArray>()
        for (p in pixels) {
            if (p ushr 24 < 128) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val acc = bins.getOrPut(key) { LongArray(4) }
            acc[0]++; acc[1] += r.toLong(); acc[2] += g.toLong(); acc[3] += b.toLong()
        }
        val total = bins.values.sumOf { it[0] }.coerceAtLeast(1)
        return bins.values.sortedByDescending { it[0] }
            .filter { it[0] * 200 >= total } // at least 0.5% of the logo
            .map { a ->
                val n = a[0].toDouble()
                (0xFF shl 24) or ((a[1] / n).roundToInt() shl 16) or ((a[2] / n).roundToInt() shl 8) or (a[3] / n).roundToInt()
            }
            .fold(mutableListOf<Int>()) { out, c -> if (out.none { distance(it, c) < 48 }) out += c; out }
            .take(count)
    }

    private fun distance(a: Int, b: Int): Int {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble()).toInt()
    }

    /**
     * Adds [logo] as a title layer at [atUs] (or over the whole video when [wholeVideo]), placed at its spot in a
     * frame [frameAspect] wide. Returns doc and clip id.
     */
    /**
     * Puts the credit [ref] on the main video track as an intro (everything else moves later) or an outro
     * (after the last clip), whatever the edit mode. Returns the document and the new clip id, or null when the
     * media has no length or there is no unlocked video track.
     */
    fun addCredit(doc: ProjectDocument, ref: MediaRef, intro: Boolean, newId: () -> String): Pair<ProjectDocument, String>? {
        val length = if (ref.kind == MediaKind.IMAGE) ImportPlanner.DEFAULT_IMAGE_DURATION_US else ref.durationUs
        if (length <= 0) return null
        val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO && !it.locked } ?: return null
        val fr = doc.timeline.frameRate
        var tl = doc.timeline
        val start = if (intro) 0L else fr.snap(doc.timeline.durationUs)
        if (intro) tl = Edits.insertGap(tl, 0, length, newId)
        val id = newId()
        val clip = Clip(id, ref.id, start, 0, length)
        tl = tl.copy(tracks = tl.tracks.map { t -> if (t.id == main.id) t.copy(clips = t.clips + clip) else t })
        return doc.copy(timeline = tl, media = if (doc.media.any { it.id == ref.id }) doc.media else doc.media + ref) to id
    }

    /** The title look that draws [frame]: a border, a double border (thin inner line) or a line. */
    fun frameStyle(frame: BrandFrame): TitleStyle {
        val outer = TitleBlock(shape = TitleShape.FRAME, color = frame.color, sizeFraction = frame.thickness, extent = frame.extent, offsetY = 0f)
        val blocks = when (frame.kind) {
            FrameKind.FRAME -> listOf(outer)
            FrameKind.DOUBLE -> listOf(outer, outer.copy(sizeFraction = frame.thickness * 0.4f, extent = frame.extent + frame.thickness * 2.5f))
            FrameKind.LINE -> listOf(TitleBlock(shape = TitleShape.LINE, color = frame.color, sizeFraction = frame.thickness, extent = frame.extent, offsetY = frame.offsetY))
        }
        return TitleStyle(text = "", shadow = false, animIn = TitleAnim.FADE, animOut = TitleAnim.FADE, blocks = blocks)
    }

    /** Adds [frame] as a title layer at [atUs], or over the whole video when [wholeVideo]. Returns doc and clip id. */
    fun addFrame(doc: ProjectDocument, frame: BrandFrame, atUs: Long, wholeVideo: Boolean, newId: () -> String): Pair<ProjectDocument, String> {
        val length = doc.timeline.durationUs
        val (start, duration) = if (wholeVideo && length > 0) 0L to length else atUs to Titles.DEFAULT_DURATION_US
        return Titles.add(doc, start, frameStyle(frame), newId, durationUs = duration)
    }

    fun addLogo(
        doc: ProjectDocument,
        logo: BrandLogo,
        atUs: Long,
        frameAspect: Float,
        wholeVideo: Boolean,
        newId: () -> String,
    ): Pair<ProjectDocument, String> {
        val length = doc.timeline.durationUs
        val (start, duration) = if (wholeVideo && length > 0) 0L to length else atUs to Titles.DEFAULT_DURATION_US
        return Titles.add(doc, start, logo.style, newId, durationUs = duration, props = placed(ClipProps(), logo.style, frameAspect, 0, duration))
    }
}
