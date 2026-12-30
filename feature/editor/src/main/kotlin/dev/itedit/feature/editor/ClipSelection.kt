package dev.itedit.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.TitleRenderer
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.Titles
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Prop
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val AMBER = Color(0xFFE0A526)

/** Selected text/image/video clip as it sits on the preview: centre and half size in pixels, rotation in degrees. */
internal class SelectionBox(val cx: Float, val cy: Float, val halfW: Float, val halfH: Float, val rotation: Float, val scale: Float) {
    /** The four corners, clockwise from top-left, rotated about the centre. */
    fun corners(): List<Offset> {
        val r = Math.toRadians(rotation.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        return listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (sx, sy) ->
            val x = sx * halfW; val y = sy * halfH
            Offset(cx + x * c - y * s, cy + x * s + y * c)
        }
    }
}

/** The box of [clip] at [timeUs] on a [w] x [h] preview, or null when it is not on screen (audio, off-time, captions). */
internal fun selectionBox(doc: ProjectDocument, clip: Clip?, timeUs: Long, w: Int, h: Int): SelectionBox? {
    if (clip == null || timeUs !in clip) return null
    val src = clip.sourceAt(timeUs)
    val p = clip.props
    val scale = p.scale.at(src).coerceAtLeast(0.01f)
    val cx = w / 2f + p.x.at(src) * w / 2f
    val cy = h / 2f + p.y.at(src) * h / 2f
    val (halfW, halfH) = if (Titles.isTitle(clip)) {
        val layer = Titles.layers(doc).firstOrNull { it.clipId == clip.id } ?: return null
        TitleRenderer.halfExtents(w, h, layer, null)
    } else {
        val m = doc.mediaById(clip.mediaId)?.takeIf { it.kind != MediaKind.AUDIO && it.width > 0 && it.height > 0 } ?: return null
        val turned = m.rotationDegrees % 180 != 0
        // The crop is cut from the picture before it is fitted to the frame, so the box follows the cropped shape.
        val crop = clip.props.crop
        val mw = (if (turned) m.height else m.width).toFloat() * (1f - crop.left - crop.right)
        val mh = (if (turned) m.width else m.height).toFloat() * (1f - crop.top - crop.bottom)
        val fit = minOf(w / mw, h / mh)
        mw * fit / 2f to mh * fit / 2f
    }
    return SelectionBox(cx, cy, halfW * scale, halfH * scale, p.rotation.at(src), scale)
}

/** Amber frame with four round corner handles around the selected clip (drag a corner to scale and rotate it). */
@Composable
internal fun ClipSelectionOverlay(doc: ProjectDocument, clip: Clip?, timeUs: Long, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val box = selectionBox(doc, clip, timeUs, size.width.toInt(), size.height.toInt()) ?: return@Canvas
        rotate(box.rotation, Offset(box.cx, box.cy)) {
            drawRect(AMBER, Offset(box.cx - box.halfW, box.cy - box.halfH), androidx.compose.ui.geometry.Size(box.halfW * 2, box.halfH * 2), style = Stroke(2.dp.toPx()))
        }
        if (clip != null && Titles.isTitle(clip)) {
            // Text gets the same four controls as a caption: edit, more, move, scale.
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 14.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; color = android.graphics.Color.BLACK
            }
            box.corners().zip(listOf("✎", "⋯", "⤡", "✥")).forEach { (c, glyph) ->
                drawCircle(AMBER, 15.dp.toPx(), c)
                drawContext.canvas.nativeCanvas.drawText(glyph, c.x, c.y + paint.textSize * 0.35f, paint)
            }
            return@Canvas
        }
        for (c in box.corners()) {
            drawCircle(Color.White, 8.dp.toPx(), c)
            drawCircle(AMBER, 6.dp.toPx(), c)
        }
    }
}

/**
 * Corner handles of the selected clip: dragging one scales the clip by how far the finger moves from the centre and
 * twists it by the angle swept. One undo step per drag. A touch away from a corner falls through to the other gestures.
 */
internal fun Modifier.cornerGestures(vm: EditorViewModel, doc: () -> ProjectDocument, clip: () -> Clip?, playhead: () -> Long,
    onEdit: (String) -> Unit = {}, onMore: () -> Unit = {},
): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val c = clip() ?: return@awaitEachGesture
            val t = playhead()
            val box = selectionBox(doc(), c, t, size.width, size.height) ?: return@awaitEachGesture
            val reach = 24.dp.toPx()
            val corners = box.corners()
            val hit = corners.indexOfFirst { (it - down.position).getDistance() <= reach }
            if (hit < 0) return@awaitEachGesture
            down.consume()
            if (Titles.isTitle(c)) {
                // Corners clockwise from top-left: 0 edit, 1 more, 2 scale, 3 move.
                if (hit == 0 || hit == 1) {
                    do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                    if (hit == 0) onEdit(c.id) else onMore()
                    return@awaitEachGesture
                }
                if (hit == 3) {
                    val src = c.sourceAt(t)
                    var x = c.props.x.at(src); var y = c.props.y.at(src)
                    var last = down.position
                    do {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        x = (x + (ch.position.x - last.x) * 2f / size.width).coerceIn(Prop.X.min, Prop.X.max)
                        y = (y + (ch.position.y - last.y) * 2f / size.height).coerceIn(Prop.Y.min, Prop.Y.max)
                        last = ch.position
                        vm.previewClipProps(c.id, mapOf(Prop.X to x, Prop.Y to y))
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                    vm.commitClipPropDrag()
                    return@awaitEachGesture
                }
            }
            val centre = Offset(box.cx, box.cy)
            fun angle(o: Offset) = Math.toDegrees(atan2((o.y - centre.y).toDouble(), (o.x - centre.x).toDouble())).toFloat()
            val d0 = (down.position - centre).getDistance().coerceAtLeast(1f)
            val a0 = angle(down.position)
            val rot0 = box.rotation
            val scale0 = box.scale
            var moved = false
            do {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                val d = (ch.position - centre).getDistance()
                moved = true
                vm.previewClipProps(
                    c.id,
                    mapOf(
                        Prop.SCALE to (scale0 * d / d0).coerceIn(Prop.SCALE.min, Prop.SCALE.max),
                        Prop.ROTATION to (rot0 + ((angle(ch.position) - a0 + 540f) % 360f - 180f)).coerceIn(Prop.ROTATION.min, Prop.ROTATION.max),
                    ),
                )
                e.changes.forEach { it.consume() }
            } while (e.changes.any { it.pressed })
            if (moved) vm.commitClipPropDrag()
        }
    }
