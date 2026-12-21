package dev.itedit.core.media

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import dev.itedit.core.project.VizKind
import dev.itedit.core.project.VizStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws one frame of an audio visualizer into a box centred on the canvas origin, [w] wide and [h] tall. [levels]
 * are 0..1 per bar. [top] and [bottom] are the layer colours (bottom may equal top), [seconds] drives the circle spin.
 */
object VizPainter {
    fun draw(canvas: Canvas, viz: VizStyle, levels: FloatArray, w: Float, h: Float, top: Int, bottom: Int, seconds: Float) {
        val n = levels.size
        if (n == 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            if (bottom != top && !viz.rainbow) shader = LinearGradient(0f, -h / 2, 0f, h / 2, top, bottom, Shader.TileMode.CLAMP)
            else color = top
            if (viz.rounded) { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            if (viz.glow) maskFilter = BlurMaskFilter(max(2f, h * 0.03f), BlurMaskFilter.Blur.NORMAL)
        }
        fun tint(i: Int) { if (viz.rainbow) { paint.shader = null; paint.color = Color.HSVToColor(floatArrayOf(360f * i / n, 0.8f, 1f)) } }
        val slot = w / n
        val barW = slot * viz.thickness.coerceIn(0.1f, 1f)
        val minH = min(h * 0.02f, barW)
        when (viz.kind) {
            VizKind.BARS -> for (i in 0 until n) {
                tint(i)
                val bh = max(minH, levels[i] * h)
                val cx = -w / 2 + slot * (i + 0.5f)
                val r = if (viz.rounded) barW / 2 else 0f
                canvas.drawRoundRect(RectF(cx - barW / 2, h / 2 - bh, cx + barW / 2, h / 2), r, r, paint)
            }
            VizKind.MIRROR -> for (i in 0 until n) {
                tint(i)
                val bh = max(minH, levels[i] * h)
                val cx = -w / 2 + slot * (i + 0.5f)
                val r = if (viz.rounded) barW / 2 else 0f
                canvas.drawRoundRect(RectF(cx - barW / 2, -bh / 2, cx + barW / 2, bh / 2), r, r, paint)
            }
            VizKind.BLOCKS -> {
                val rows = 10
                val cell = h / rows
                for (i in 0 until n) {
                    tint(i)
                    val cx = -w / 2 + slot * (i + 0.5f)
                    val lit = max(1, (levels[i] * rows).toInt())
                    for (r in 0 until lit) {
                        val y = h / 2 - (r + 1) * cell
                        canvas.drawRect(RectF(cx - barW / 2, y + cell * 0.12f, cx + barW / 2, y + cell * 0.88f), paint)
                    }
                }
            }
            VizKind.DOTS -> for (i in 0 until n) {
                tint(i)
                val cx = -w / 2 + slot * (i + 0.5f)
                canvas.drawCircle(cx, h / 2 - barW / 2 - levels[i] * (h - barW).coerceAtLeast(0f), barW / 2, paint)
            }
            VizKind.LINE, VizKind.FILLED -> {
                val path = Path()
                for (i in 0 until n) {
                    val x = -w / 2 + w * i / max(1, n - 1)
                    val y = h / 2 - levels[i] * h
                    if (i == 0) path.moveTo(x, y) else {
                        val px = -w / 2 + w * (i - 1) / max(1, n - 1)
                        val py = h / 2 - levels[i - 1] * h
                        path.quadTo(px, py, (px + x) / 2, (py + y) / 2)
                    }
                }
                path.lineTo(w / 2, h / 2 - levels[n - 1] * h)
                if (viz.kind == VizKind.FILLED) {
                    path.lineTo(w / 2, h / 2); path.lineTo(-w / 2, h / 2); path.close()
                    paint.style = Paint.Style.FILL
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = max(2f, barW.coerceAtMost(h * 0.06f))
                }
                if (viz.rainbow) paint.shader = LinearGradient(-w / 2, 0f, w / 2, 0f, IntArray(7) { Color.HSVToColor(floatArrayOf(360f * it / 7, 0.8f, 1f)) }, null, Shader.TileMode.CLAMP)
                canvas.drawPath(path, paint)
            }
            VizKind.CIRCLE -> {
                val radius = min(w, h) * 0.3f
                val reach = min(w, h) * 0.2f
                val spin = Math.toRadians((viz.spin * 6f * seconds).toDouble()).toFloat()
                val step = (2 * PI / n).toFloat()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = max(2f, 2 * PI.toFloat() * radius / n * viz.thickness.coerceIn(0.1f, 1f))
                for (i in 0 until n) {
                    tint(i)
                    val a = spin + i * step - (PI / 2).toFloat()
                    val len = max(reach * 0.05f, levels[i] * reach)
                    canvas.drawLine(cos(a) * radius, sin(a) * radius, cos(a) * (radius + len), sin(a) * (radius + len), paint)
                }
            }
        }
    }
}
