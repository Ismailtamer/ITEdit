package dev.itedit.feature.editor

import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.CaptionRenderLayer
import dev.itedit.core.media.CaptionRenderer
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.CaptionPlacement
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.timeline.Track
import kotlinx.coroutines.withTimeoutOrNull

/** A live drag of one caption's placement; shown on the preview and saved on release as one undo step. */
internal data class CaptionDrag(val clipId: String, val placement: CaptionPlacement)

/** The caption under the playhead, ready to draw or hit-test. */
internal class ActiveCaption(
    val clipId: String,
    val style: SubtitleStyle,
    val cue: CaptionWords.Cue,
    val typeface: Typeface?,
    val layers: List<CaptionRenderLayer>,
    val layerIndex: Int,
    val bilingualMode: BilingualMode,
) {
    val placement: CaptionPlacement get() = cue.placement ?: CaptionPlacement(y = style.positionY)
}

/**
 * Resolves the visible caption layers (up to 2 tracks: index 0 = primary/bottom, index 1 = stacked/top) at
 * [playheadUs], applying any live edit [override] or [drag] and preserving per-speaker [dev.itedit.core.project.SpeakerLook].
 */
@Composable
internal fun rememberVisibleCaptionLayers(
    doc: ProjectDocument,
    playheadUs: Long,
    fonts: FontLibrary,
    override: CaptionOverride?,
    drag: CaptionDrag?,
): List<CaptionRenderLayer> {
    val tracks = Captions.visibleTracks(doc)
    val l0 = rememberCaptionLayerForTrack(doc, tracks.getOrNull(0), playheadUs, fonts, override, drag)
    val l1 = rememberCaptionLayerForTrack(doc, tracks.getOrNull(1), playheadUs, fonts, override, drag)
    return listOfNotNull(l0, l1)
}

@Composable
private fun rememberCaptionLayerForTrack(
    doc: ProjectDocument,
    track: Track?,
    playheadUs: Long,
    fonts: FontLibrary,
    override: CaptionOverride?,
    drag: CaptionDrag?,
): CaptionRenderLayer? {
    val clip = track?.clips?.firstOrNull { Captions.isCaption(it) && playheadUs in it }
    val edited = clip?.let { c -> override?.takeIf { it.clipId == c.id } }
    val style = track?.let { Captions.style(doc, it.id) }
        ?.let { s -> edited?.positionY?.let { s.copy(positionY = it) } ?: s }
        ?: SubtitleStyle()
    val typeface = rememberTypeface(fonts, style.fontKey)
    if (track == null) return null
    val text = clip?.let { Captions.displayText(doc, track.id, it, edited?.text ?: Captions.text(doc, it)) }
        ?.takeIf { it.isNotBlank() }
    val placed = clip?.let { c -> drag?.takeIf { it.clipId == c.id }?.placement ?: Captions.placement(doc, c.id) }
    val cue = remember(doc, track.id, clip, text, placed) {
        if (clip == null || text == null) null
        else CaptionWords.Cue(
            clip.startUs,
            clip.endUs,
            text,
            CaptionWords.timings(doc, track.id, clip, text),
            placed,
            Captions.lookOf(doc, clip),
        )
    }
    return CaptionRenderLayer(cue, style, typeface)
}

@Composable
internal fun rememberActiveCaption(
    doc: ProjectDocument, playheadUs: Long, fonts: FontLibrary, override: CaptionOverride?, drag: CaptionDrag?,
): ActiveCaption? {
    val tracks = Captions.visibleTracks(doc)
    val layers = rememberVisibleCaptionLayers(doc, playheadUs, fonts, override, drag)
    val primary = Captions.primaryTrack(doc)?.takeIf { !it.muted } ?: return null
    val layerIndex = tracks.indexOfFirst { it.id == primary.id }
    val layer = layers.getOrNull(layerIndex)
    val clip = primary.clips.firstOrNull { Captions.isCaption(it) && playheadUs in it }
    val cue = layer?.cue ?: return null
    if (clip == null) return null
    val face = rememberTypeface(fonts, Captions.lookOf(doc, clip)?.fontKey) ?: layer.typeface
    return ActiveCaption(clip.id, layer.style, cue, face, layers, layerIndex, doc.bilingualMode)
}

private enum class Handle { EDIT, MORE, MOVE, SCALE }

private val AMBER = Color(0xFFE0A526)

private fun RectF.toRect() = Rect(left, top, right, bottom)

/** Pixel box of the caption (with room for the corner handles) for a preview of [size]. */
private fun boxOf(renderer: CaptionRenderer, c: ActiveCaption, size: IntSize, timeUs: Long): Rect? =
    renderer.boundsLayers(size.width, size.height, c.layers, c.layerIndex, c.bilingualMode, timeUs)?.toRect()

private fun handleCenter(r: Rect, h: Handle) = when (h) {
    Handle.EDIT -> r.topLeft
    Handle.MORE -> r.topRight
    Handle.MOVE -> r.bottomLeft
    Handle.SCALE -> r.bottomRight
}

private val HANDLE_GLYPHS = listOf(Handle.EDIT to "✎", Handle.MORE to "⋯", Handle.MOVE to "✥", Handle.SCALE to "⤡")

/** Frame, four corner handles (edit, more, move, scale) around the selected caption on the preview. */
@Composable
internal fun CaptionHandlesOverlay(caption: ActiveCaption?, playheadUs: Long, selected: Boolean, modifier: Modifier = Modifier) {
    if (caption == null || !selected) return
    val renderer = remember { CaptionRenderer() }
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            color = android.graphics.Color.BLACK
        }
    }
    Canvas(modifier) {
        val r = boxOf(renderer, caption, IntSize(size.width.toInt(), size.height.toInt()), playheadUs) ?: return@Canvas
        drawRect(AMBER, r.topLeft, r.size, style = Stroke(2.dp.toPx()))
        paint.textSize = 14.dp.toPx()
        for ((h, glyph) in HANDLE_GLYPHS) {
            val c = handleCenter(r, h)
            drawCircle(AMBER, 15.dp.toPx(), c)
            drawContext.canvas.nativeCanvas.drawText(glyph, c.x, c.y + paint.textSize * 0.35f, paint)
        }
    }
}

/**
 * Touch handling for the caption on the preview. Tap an unselected caption to select it; long-press for detailed
 * editing; with it selected: the corner handles (edit, more, move, scale), or drag/pinch/twist the caption itself.
 * Only this caption's placement changes. Sits inside [layerGestures], so a touch elsewhere falls through to it.
 */
internal fun Modifier.captionGestures(
    caption: () -> ActiveCaption?,
    playhead: () -> Long,
    selected: () -> Boolean,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onMore: () -> Unit,
    onDrag: (CaptionDrag?) -> Unit,
    onCommit: (CaptionDrag) -> Unit,
    onGuide: (Int) -> Unit = {},
): Modifier = pointerInput(Unit) {
    val renderer = CaptionRenderer()
    var lastTapAt = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val c = caption() ?: return@awaitEachGesture
        val box = boxOf(renderer, c, size, playhead()) ?: return@awaitEachGesture
        val reach = 22.dp.toPx()
        val isSelected = selected()
        val handle = if (isSelected) Handle.values().firstOrNull { (handleCenter(box, it) - down.position).getDistance() <= reach } else null
        if (handle == null && !Rect(box.left - reach / 2, box.top - reach / 2, box.right + reach / 2, box.bottom + reach / 2).contains(down.position)) return@awaitEachGesture
        down.consume()

        if (handle == Handle.EDIT || handle == Handle.MORE) {
            do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
            if (handle == Handle.EDIT) onEdit(c.clipId) else onMore()
            return@awaitEachGesture
        }
        if (handle == null) {
            // Body: long press edits, a tap selects, a drag moves (only when already selected).
            var out = 0
            val timedOut = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.none { it.pressed }) { out = 1; break }
                    if (e.changes.size > 1 || (e.changes[0].position - down.position).getDistance() > viewConfiguration.touchSlop) { out = 2; break }
                }
            } == null
            if (timedOut) {
                onEdit(c.clipId)
                do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                return@awaitEachGesture
            }
            if (out == 1 || !isSelected) {
                val now = System.currentTimeMillis()
                // A second tap on the selected caption opens its editor.
                if (!isSelected) onSelect(c.clipId) else if (now - lastTapAt < 350) onEdit(c.clipId)
                lastTapAt = now
                return@awaitEachGesture
            }
        }
        var p = c.cue.placement ?: CaptionPlacement(
            x = if (size.width > 0) (box.center.x / size.width).coerceIn(0f, 1f) else 0.5f,
            y = if (size.height > 0) (box.center.y / size.height).coerceIn(0f, 1f) else c.style.positionY,
        )
        var moved = false
        var rawRotation = p.rotation
        val center = box.center
        do {
            val e = awaitPointerEvent()
            if (handle == Handle.SCALE) {
                val ch = e.changes[0]
                val d0 = (ch.previousPosition - center).getDistance()
                val d1 = (ch.position - center).getDistance()
                if (d0 > 1f && d1 != d0) { p = p.copy(scale = (p.scale * d1 / d0).coerceIn(0.3f, 4f)); moved = true }
            } else {
                val pan = e.calculatePan()
                val zoom = e.calculateZoom()
                val rot = e.calculateRotation()
                if (pan != Offset.Zero || zoom != 1f || rot != 0f) {
                    moved = true
                    var rotation = p.rotation
                    if (handle != Handle.MOVE) {
                        // Twist locks to multiples of 90° within SNAP_DEGREES; the raw angle keeps accumulating.
                        rawRotation += rot
                        val nearest = Math.round(rawRotation / 90f) * 90f
                        val snapped = kotlin.math.abs(rawRotation - nearest) <= SNAP_DEGREES
                        rotation = if (snapped) nearest else rawRotation
                        if (rot != 0f) onGuide(if (snapped) GUIDE_SNAPPED else GUIDE_ROTATING)
                    }
                    p = p.copy(
                        x = (p.x + pan.x / size.width).coerceIn(0f, 1f),
                        y = (p.y + pan.y / size.height).coerceIn(0f, 1f),
                        scale = if (handle == Handle.MOVE) p.scale else (p.scale * zoom).coerceIn(0.3f, 4f),
                        rotation = rotation,
                    )
                }
            }
            if (moved) { onDrag(CaptionDrag(c.clipId, p)); e.changes.forEach { it.consume() } }
        } while (e.changes.any { it.pressed })
        onDrag(null)
        onGuide(GUIDE_NONE)
        if (moved) onCommit(CaptionDrag(c.clipId, p))
    }
}
