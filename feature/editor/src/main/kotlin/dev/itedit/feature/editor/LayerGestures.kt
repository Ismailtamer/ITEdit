package dev.itedit.feature.editor

import dev.itedit.core.media.TitleRenderer
import dev.itedit.core.project.TitleLayer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Prop

/**
 * Preview gestures (P2-05, like CapCut/VN): with a video or layer clip selected under the playhead, one finger
 * moves it, two fingers pinch-scale and rotate it; the whole gesture is one undo step. A tap without movement
 * calls [onTap] (play/pause).
 */
internal fun Modifier.layerGestures(vm: EditorViewModel, clip: () -> Clip?, playhead: () -> Long, onTap: () -> Unit, onGuide: (Int) -> Unit = {}): Modifier =
    // Keyed on nothing: the gesture reads the latest clip at touch-down, so live edits don't restart it.
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = true)
            val playheadUs = playhead()
            val active = clip()?.takeIf { playheadUs in it }
            val src = active?.sourceAt(playheadUs) ?: 0L
            var x = active?.props?.x?.at(src) ?: 0f
            var y = active?.props?.y?.at(src) ?: 0f
            var scale = active?.props?.scale?.at(src) ?: 1f
            var rawRotation = active?.props?.rotation?.at(src) ?: 0f
            var rotation = rawRotation
            var moved = false
            do {
                val event = awaitPointerEvent()
                if (active != null) {
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()
                    val rot = event.calculateRotation()
                    if (pan != Offset.Zero || zoom != 1f || rot != 0f) {
                        moved = true
                        // The preview frame spans 2 NDC units each way; our y grows downward like the screen.
                        x = (x + pan.x * 2f / size.width).coerceIn(Prop.X.min, Prop.X.max)
                        y = (y + pan.y * 2f / size.height).coerceIn(Prop.Y.min, Prop.Y.max)
                        scale = (scale * zoom).coerceIn(Prop.SCALE.min, Prop.SCALE.max)
                        // Rotation locks to horizontal/vertical (multiples of 90°) within SNAP_DEGREES; the raw angle keeps accumulating.
                        rawRotation = (rawRotation + rot).coerceIn(Prop.ROTATION.min, Prop.ROTATION.max)
                        val nearest = Math.round(rawRotation / 90f) * 90f
                        val snapped = kotlin.math.abs(rawRotation - nearest) <= SNAP_DEGREES
                        rotation = if (snapped) nearest else rawRotation
                        if (rot != 0f) onGuide(if (snapped) GUIDE_SNAPPED else GUIDE_ROTATING)
                        vm.previewClipProps(
                            active.id,
                            mapOf(Prop.X to x, Prop.Y to y, Prop.SCALE to scale, Prop.ROTATION to rotation),
                        )
                        event.changes.forEach { it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
            onGuide(GUIDE_NONE)
            if (moved) vm.commitClipPropDrag() else onTap()
        }
    }

/** Rotation guide states: hidden, dim while twisting, bright when locked to a multiple of 90°. */
internal const val GUIDE_NONE = 0
internal const val GUIDE_ROTATING = 1
internal const val GUIDE_SNAPPED = 2

/** Centre guide while a caption is dragged: dim, then bright when its centre sits on the frame centre. */
internal const val GUIDE_MOVING = 3
internal const val GUIDE_CENTERED_X = 4
internal const val GUIDE_CENTERED_Y = 5
internal const val GUIDE_CENTERED_XY = 6

/** How close (fraction of the frame) a dragged caption must be to the centre to lock onto it. */
internal const val CENTER_SNAP = 0.012f

/** How close (degrees) a rotation must be to a multiple of 90 to lock onto it. */
internal const val SNAP_DEGREES = 4f

/** Epoch millis of the last tap that landed on a title, so the preview's tap-to-play ignores it. */
internal object TitleTap { @Volatile var at = 0L }

/**
 * Tap a title on the preview to select it, tap the selected one twice to open its text panel. Drags are left to
 * [layerGestures], which moves the selected clip; this only watches and never consumes.
 */
internal fun Modifier.titleGestures(
    layers: () -> List<TitleLayer>,
    playhead: () -> Long,
    selectedId: () -> String?,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
): Modifier = pointerInput(Unit) {
    var lastId: String? = null
    var lastAt = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val t = playhead()
        // The topmost (last drawn) title under the finger.
        val hit = layers().lastOrNull { it.clipId.isNotEmpty() && it.isActive(t) && TitleRenderer.hits(size.width, size.height, it, t, null, down.position.x, down.position.y) }
            ?: return@awaitEachGesture
        var moved = false
        do {
            val e = awaitPointerEvent()
            if (e.changes.size > 1 || (e.changes[0].position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
        } while (e.changes.any { it.pressed })
        if (moved) return@awaitEachGesture
        val now = System.currentTimeMillis()
        TitleTap.at = now
        if (selectedId() == hit.clipId && lastId == hit.clipId && now - lastAt < 350) onEdit(hit.clipId)
        else if (selectedId() != hit.clipId) onSelect(hit.clipId)
        lastId = hit.clipId
        lastAt = now
    }
}
