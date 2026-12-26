package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import dev.itedit.core.project.BehindMath
import dev.itedit.core.project.BehindSubject

/**
 * Text behind a picture element: draws with [draw] into a layer and then erases the layer wherever the stored subject
 * matte of the base clip says the object is, so the object stands in front of the letters. Titles and captions share it.
 * The matte covers the whole frame; a base clip that is letterboxed or transformed is not accounted for.
 */
object BehindPainter {
    @Volatile private var context: Context? = null
    private val cache = object : LinkedHashMap<String, Matte?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Matte?>) = size > 4
    }

    /** Call once at app start so preview and export find the mattes. */
    fun init(context: Context) { this.context = context.applicationContext }

    private fun matte(id: String): Matte? = synchronized(cache) {
        // A missing matte is remembered too, so a project from another phone does not hit the disk every frame.
        if (cache.containsKey(id)) cache[id] else (context?.let { CutoutMattes.load(it, id) }).also { cache[id] = it }
    }

    /** Forget a cached matte after it was rebuilt or deleted. */
    fun forget(id: String) = synchronized(cache) { cache.remove(id) }

    private val erase = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val mask = Bitmap.createBitmap(SelfieSegmenter.SIDE, SelfieSegmenter.SIDE, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(SelfieSegmenter.SIDE * SelfieSegmenter.SIDE)

    /** Runs [draw] on [canvas], hiding what lands on the object when [behind] is set and its matte is on this phone. */
    fun draw(canvas: Canvas, width: Int, height: Int, behind: BehindSubject?, timeUs: Long, draw: () -> Unit) {
        val m = behind?.let { matte(it.matteId) }
        if (behind == null || m == null) return draw()
        val saved = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        draw()
        synchronized(mask) {
            BehindMath.hideMask(m.data, m.count, m.side * m.side, m.startUs, m.stepUs, behind, timeUs, pixels)
            mask.setPixels(pixels, 0, m.side, 0, 0, m.side, m.side)
            canvas.drawBitmap(mask, null, Rect(0, 0, width, height), erase)
        }
        canvas.restoreToCount(saved)
    }
}
