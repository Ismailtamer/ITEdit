package dev.itedit.core.media

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import dev.itedit.core.project.Depth3D
import dev.itedit.core.project.Depth3DMath

/** Matrix that draws [r] turned by [ax]/[ay] degrees about its centre, seen from [focal] pixels away. */
internal fun perspectiveMatrix(r: RectF, ax: Float, ay: Float, focal: Float): Matrix {
    val cx = r.centerX()
    val cy = r.centerY()
    val hw = r.width() / 2f
    val hh = r.height() / 2f
    val src = floatArrayOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom)
    val dst = FloatArray(8)
    val corners = arrayOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh)
    for ((i, c) in corners.withIndex()) {
        val (px, py) = Depth3DMath.project(c.first, c.second, ax, ay, focal)
        dst[i * 2] = cx + px
        dst[i * 2 + 1] = cy + py
    }
    // Exactly edge-on the quad has no width and cannot be mapped: draw nothing for that instant.
    return Matrix().also { if (!it.setPolyToPoly(src, 0, dst, 0, 4)) it.setScale(0f, 0f) }
}

private val layerPaint = Paint()

/** Draws [content] with the 3D look [d]: turned/tilted about the centre of [bounds] and with an extruded body behind it. */
internal fun drawDepth(canvas: Canvas, d: Depth3D, timeSec: Float, bounds: RectF, size: Float, content: () -> Unit) {
    if (!d.isOn) { content(); return }
    val (ax, ay) = Depth3DMath.angles(d, timeSec)
    val save = canvas.save()
    if (ax != 0f || ay != 0f) canvas.concat(perspectiveMatrix(bounds, ax, ay, Depth3DMath.focal(d, size)))
    val steps = Depth3DMath.steps(d)
    val room = RectF(bounds).also { it.inset(-size * (d.extrude + 0.2f), -size * (d.extrude + 0.2f)) }
    for (i in steps downTo 1) {
        val (ox, oy) = Depth3DMath.offset(d, i, steps, size)
        val k = Depth3DMath.darkness(d, i, steps)
        layerPaint.colorFilter = PorterDuffColorFilter(darken(d.extrudeColor, k), PorterDuff.Mode.SRC_IN)
        val s = canvas.save()
        canvas.translate(ox, oy)
        canvas.saveLayer(room, layerPaint)
        content()
        canvas.restore()
        canvas.restoreToCount(s)
    }
    layerPaint.colorFilter = null
    content()
    canvas.restoreToCount(save)
}

private fun darken(color: Int, k: Float): Int {
    val f = 1f - 0.6f * k
    return Color.argb(255, (Color.red(color) * f).toInt(), (Color.green(color) * f).toInt(), (Color.blue(color) * f).toInt())
}
