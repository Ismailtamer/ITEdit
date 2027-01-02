package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import dev.itedit.core.project.ParticleMath
import dev.itedit.core.project.Particles

/** Draws a [Particles] field: each dot is a soft round sprite tinted in the layer colour. */
object ParticlePainter {
    private val sprites = HashMap<Int, Bitmap>()

    /** White disc whose edge softens with [glow] (0 = hard edge, 1 = all halo), 64 px. */
    private fun sprite(glow: Float): Bitmap = synchronized(sprites) {
        val key = (glow.coerceIn(0f, 1f) * 10).toInt()
        sprites.getOrPut(key) {
            val size = 64
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val solid = 1f - key / 10f * 0.85f
            val shader = RadialGradient(
                size / 2f, size / 2f, size / 2f,
                intArrayOf(Color.WHITE, Color.WHITE, Color.argb(0, 255, 255, 255)),
                floatArrayOf(0f, solid * 0.9f, 1f), Shader.TileMode.CLAMP,
            )
            Canvas(bmp).drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
            bmp
        }
    }

    /** Draws the dots at [localUs] over the whole [w] x [h] frame, at overall opacity [alpha]. */
    fun draw(canvas: Canvas, w: Int, h: Int, p: Particles, color: Int, localUs: Long, alpha: Float) {
        val bmp = sprite(p.glow)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        val rect = RectF()
        for (d in ParticleMath.dots(p, localUs, w.toFloat() / h)) {
            val a = d.alpha * alpha * (Color.alpha(color) / 255f)
            if (a <= 0.01f) continue
            // The sprite's visible core is smaller than its box, so the box is drawn twice the radius.
            val r = d.radius * h * 2f
            rect.set(d.x * w - r, d.y * h - r, d.x * w + r, d.y * h + r)
            paint.alpha = (a * 255).toInt()
            canvas.drawBitmap(bmp, null, rect, paint)
        }
    }
}
