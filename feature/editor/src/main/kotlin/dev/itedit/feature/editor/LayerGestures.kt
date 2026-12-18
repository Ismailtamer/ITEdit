package dev.itedit.feature.editor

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
internal fun Modifier.layerGestures(vm: EditorViewModel, clip: () -> Clip?, playhead: () -> Long, onTap: () -> Unit, onGuide: (Boolean) -> Unit = {}): Modifier =
    // Keyed on nothing: the gesture reads the latest clip at touch-down, so live edits don't restart it.
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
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
                        onGuide(snapped && rot != 0f)
                        vm.previewClipProps(
                            active.id,
                            mapOf(Prop.X to x, Prop.Y to y, Prop.SCALE to scale, Prop.ROTATION to rotation),
                        )
                        event.changes.forEach { it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
            onGuide(false)
            if (moved) vm.commitClipPropDrag() else onTap()
        }
    }

/** How close (degrees) a rotation must be to a multiple of 90 to lock onto it. */
private const val SNAP_DEGREES = 4f
