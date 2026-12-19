package dev.itedit.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.itedit.core.timeline.Bezier

/** Visible value range of the graph, so overshoot and anticipate curves fit. */
private const val Y_MIN = -0.6f
private const val Y_MAX = 1.6f

/**
 * Bezier graph editor for one keyframe segment (P2-13): time left to right, progress bottom to top. Drag the two
 * handles; the curve is committed (one undo step) when the finger lifts.
 */
@Composable
internal fun CurveEditor(curve: Bezier, onCommit: (Bezier) -> Unit) {
    var c by remember(curve) { mutableStateOf(curve) }
    val commit by rememberUpdatedState(onCommit)
    val line = MaterialTheme.colorScheme.primary
    Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 8.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(160.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .pointerInput(curve) {
                    var which = 0
                    detectDragGestures(
                        onDragStart = { p ->
                            val h1 = toPx(c.x1, c.y1, size.width.toFloat(), size.height.toFloat())
                            val h2 = toPx(c.x2, c.y2, size.width.toFloat(), size.height.toFloat())
                            which = if ((p - h1).getDistance() <= (p - h2).getDistance()) 1 else 2
                        },
                        onDragEnd = { commit(c) },
                        onDrag = { change, _ ->
                            change.consume()
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val x = (change.position.x / w).coerceIn(0f, 1f)
                            val y = (Y_MAX - change.position.y / h * (Y_MAX - Y_MIN)).coerceIn(Y_MIN, Y_MAX)
                            c = if (which == 1) c.copy(x1 = x, y1 = y) else c.copy(x2 = x, y2 = y)
                        },
                    )
                },
        ) {
            val w = size.width
            val h = size.height
            val p0 = toPx(0f, 0f, w, h)
            val p3 = toPx(1f, 1f, w, h)
            val h1 = toPx(c.x1, c.y1, w, h)
            val h2 = toPx(c.x2, c.y2, w, h)
            drawLine(Color.Gray, toPx(0f, 0f, w, h).copy(x = 0f), toPx(1f, 0f, w, h), strokeWidth = 1.dp.toPx())
            drawLine(Color.Gray, toPx(0f, 1f, w, h), toPx(1f, 1f, w, h), strokeWidth = 1.dp.toPx())
            val path = Path().apply {
                moveTo(p0.x, p0.y)
                cubicTo(h1.x, h1.y, h2.x, h2.y, p3.x, p3.y)
            }
            drawPath(path, line, style = Stroke(2.dp.toPx()))
            drawLine(Color.White, p0, h1, strokeWidth = 1.dp.toPx())
            drawLine(Color.White, p3, h2, strokeWidth = 1.dp.toPx())
            drawCircle(Color.White, 7.dp.toPx(), h1)
            drawCircle(Color.White, 7.dp.toPx(), h2)
        }
        Text("Drag the dots to shape the motion between this keyframe and the next.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun toPx(x: Float, y: Float, w: Float, h: Float) = Offset(x * w, (Y_MAX - y) / (Y_MAX - Y_MIN) * h)
