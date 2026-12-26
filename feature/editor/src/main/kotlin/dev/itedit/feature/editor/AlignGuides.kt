package dev.itedit.feature.editor

import androidx.compose.ui.geometry.Rect
import dev.itedit.core.project.AlignSnap

/** A dragged box moved onto the guide lines it matched (all values are fractions of the frame). */
internal class AlignResult(val cx: Float, val cy: Float, val xs: List<Float>, val ys: List<Float>)

/** Snaps a box centred on ([cx], [cy]) with half size ([hw], [hh]) to the frame centre and to the edges and middles of [others]. */
internal fun alignBox(cx: Float, cy: Float, hw: Float, hh: Float, others: List<Rect>): AlignResult {
    val x = AlignSnap.snap(cx, hw, others.flatMap { listOf(it.left, it.center.x, it.right) }, CENTER_SNAP)
    val y = AlignSnap.snap(cy, hh, others.flatMap { listOf(it.top, it.center.y, it.bottom) }, CENTER_SNAP)
    return AlignResult(cx + x.delta, cy + y.delta, listOfNotNull(x.line), listOfNotNull(y.line))
}
