package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.text.TextPaint
import dev.itedit.core.project.BehindMath
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.BehindMode
import dev.itedit.core.project.BehindSubject
import dev.itedit.core.project.ObjectTextMath
import dev.itedit.core.project.TitleStyle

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
    fun forget(id: String) = synchronized(cache) { cache.remove(id); if (surfaceKey?.first == id) surfaceKey = null }

    private const val MESH_COLS = 48
    private const val MESH_ROWS = 64
    private var tile: Bitmap? = null

    /** A cleared frame-size picture for the flat text rows, reused between frames. */
    private fun tileBitmap(w: Int, h: Int): Bitmap = synchronized(mask) {
        val t = tile?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { tile = it }
        t.eraseColor(0)
        t
    }

    private val shadeBitmap = Bitmap.createBitmap(SelfieSegmenter.SIDE, SelfieSegmenter.SIDE, Bitmap.Config.ARGB_8888)
    private val over = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    private var surfaceKey: Pair<String, Int>? = null
    private var surfaceValue: Pair<FloatArray?, FloatArray?> = null to null

    /** Relief and shading of the object for matte frame [idx], worked out once per frame and reused. */
    private fun surface(id: String, idx: Int, m: Matte, alpha: IntArray): Pair<FloatArray?, FloatArray?> {
        if (surfaceKey == id to idx) return surfaceValue
        val n = m.side * m.side
        val luma = m.luma?.let { l -> IntArray(n) { l[idx * n + it].toInt() and 255 } }
        val depth = if (m.count == 1) m.depth?.let { d -> IntArray(n) { d[it].toInt() and 255 } } else null
        surfaceValue = ObjectTextMath.relief(alpha, m.side, luma, depth) to ObjectTextMath.shading(alpha, m.side, luma)
        surfaceKey = id to idx
        return surfaceValue
    }

    private val erase = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val keep = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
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
            canvas.drawBitmap(mask, null, Rect(0, 0, width, height), if (behind.mode == BehindMode.HIDE) erase else keep)
        }
        canvas.restoreToCount(saved)
    }

    /** Whether a title in this subject's mode lays its own text out ([drawShaped]) instead of using [draw]. */
    fun isShaped(behind: BehindSubject?) = behind != null && (behind.mode == BehindMode.FILL || behind.mode == BehindMode.WRAP)

    /**
     * Text that fills the picked object (FILL: the text repeated in mixed sizes, shown only on the object) or flows
     * around it (WRAP: words laid out line by line in the free space). The layer's own position, scale and rotation
     * are ignored: the text is bound to the object. Without the matte on this phone the text is drawn plainly.
     */
    fun drawShaped(canvas: Canvas, width: Int, height: Int, behind: BehindSubject, timeUs: Long, style: TitleStyle, typeface: Typeface?) {
        val text = style.shownText.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return
        val m = matte(behind.matteId)
        val size = style.sizeFraction * height
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface ?: Typeface.DEFAULT_BOLD
            textSize = size
            letterSpacing = style.letterSpacing
            isFakeBoldText = style.bold
            textSkewX = if (style.italic) -0.22f else 0f
            color = style.color
        }
        val rtl = ObjectTextMath.isRtl(text)
        val line = (paint.descent() - paint.ascent()) * style.lineSpacing.coerceIn(0.5f, 3f)
        fun word(canvas: Canvas, w: String, x: Float, top: Float) {
            val y = top - paint.ascent()
            if (style.outlineFraction > 0f) {
                val outline = style.outlineColor
                val outlineW = style.outlineFraction * size
                val stroke = TextPaint(paint).apply { this.style = Paint.Style.STROKE; color = outline; strokeWidth = outlineW }
                canvas.drawText(w, x, y, stroke)
            }
            canvas.drawText(w, x, y, paint)
        }
        if (m == null) {
            canvas.drawText(text, width / 2f - paint.measureText(text) / 2f, height / 2f - paint.ascent(), paint)
            return
        }
        synchronized(mask) {
            BehindMath.hideMask(m.data, m.count, m.side * m.side, m.startUs, m.stepUs, behind, timeUs, pixels)
            val alpha = IntArray(pixels.size) { pixels[it] ushr 24 }
            if (behind.mode == BehindMode.WRAP) {
                val words = text.split(' ')
                val widths = FloatArray(words.size) { paint.measureText(words[it]) }
                val margin = width * 0.04f
                val spots = ObjectTextMath.flow(
                    widths, paint.measureText(" "), line, width, height, margin, margin, rtl,
                ) { a, b -> ObjectTextMath.freeSpans(alpha, m.side, width, height, a, b, margin, size * 0.3f, size * 1.5f) }
                val turn = ObjectTextMath.hugAngles(alpha, m.side, width, height, spots, widths, line, behind.bend)
                for ((n, s) in spots.withIndex()) {
                    canvas.save()
                    canvas.rotate(turn[n], s.x + widths[s.index] / 2f, s.y + line / 2f)
                    word(canvas, words[s.index], s.x, s.y)
                    canvas.restore()
                }
            } else {
                val box = ObjectTextMath.bounds(alpha, m.side) ?: return
                val saved = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                // The rows are drawn flat on a picture the size of the frame, then bent round the object by a mesh.
                val idx = CutoutMath.frameAt(behind.sourceAt(timeUs), m.startUs, m.stepUs, m.count).index
                val (relief, shading) = surface(behind.matteId, idx, m, alpha)
                val bend = behind.bend > 0.01f || (relief != null && behind.relief > 0.01f)
                val tile = if (bend) tileBitmap(width, height) else null
                val target = tile?.let { Canvas(it) } ?: canvas
                val unit = paint.measureText("$text ")
                val rows = ObjectTextMath.fillRows(box[1] * height, box[3] * height, line)
                for ((k, row) in rows.withIndex()) {
                    target.save()
                    target.scale(row.scale, row.scale)
                    val left = box[0] * width / row.scale
                    val right = box[2] * width / row.scale
                    // Rows start part-way into the text so the lines do not line up.
                    var x = (if (rtl) right else left) + (if (rtl) 1 else -1) * unit * ((k * 0.37f) % 1f)
                    while (if (rtl) x > left - unit else x < right + unit) {
                        val start = if (rtl) x - unit else x
                        word(target, text, start, row.y / row.scale)
                        x += if (rtl) -unit else unit
                    }
                    target.restore()
                }
                if (tile != null) {
                    val verts = ObjectTextMath.bendMesh(alpha, m.side, width, height, MESH_COLS, MESH_ROWS, behind.bend, relief, behind.relief)
                    canvas.drawBitmapMesh(tile, MESH_COLS, MESH_ROWS, verts, 0, null, 0, null)
                }
                if (shading != null && behind.shade > 0.01f) {
                    // The object's own light and shade, laid over the letters only (SRC_ATOP keeps their shape).
                    val light = IntArray(shading.size) {
                        val v = shading[it] * behind.shade
                        if (v < 0f) ((-v * 0.8f * 255f).toInt().coerceIn(0, 255) shl 24) else ((v * 0.5f * 255f).toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                    }
                    shadeBitmap.setPixels(light, 0, m.side, 0, 0, m.side, m.side)
                    canvas.drawBitmap(shadeBitmap, null, Rect(0, 0, width, height), over)
                }
                mask.setPixels(pixels, 0, m.side, 0, 0, m.side, m.side)
                canvas.drawBitmap(mask, null, Rect(0, 0, width, height), keep)
                canvas.restoreToCount(saved)
            }
        }
    }
}
