package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.GifDecoder
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pictures for catalog sticker layers (P3-06e), read from the sticker cache [dir] (files named by
 * [ElementCatalog.fileName]). Stills are decoded once; Lottie animations are drawn frame by frame into a reused
 * bitmap and loop over the layer. Not shared across threads: the preview and each export make their own.
 */
class StickerFrames(private val dir: File, private val maxSide: Int = 512) {
    private val stills = HashMap<String, Bitmap>()
    private val anims = HashMap<String, Anim>()
    private val gifs = HashMap<String, Gif>()

    /** [raw] is the GIF at its own size; [bitmap] is what callers get (shrunk to [maxSide] when larger). */
    private class Gif(val decoder: GifDecoder, val raw: Bitmap, val bitmap: Bitmap) {
        var shown = -1
    }
    private val badGifs = HashSet<String>()

    private class Anim(val drawable: LottieDrawable, val bitmap: Bitmap, val durationUs: Long) {
        val canvas = Canvas(bitmap)
        var shownFrame = -1L
    }

    /** The picture of [key] at [layerTimeUs] into its layer, or null while it isn't downloaded (or is unreadable). */
    @Synchronized
    fun frame(key: String, layerTimeUs: Long): Bitmap? {
        val file = File(dir, ElementCatalog.fileName(key))
        if (!ElementCatalog.isAnimated(key)) {
            stills[key]?.let { return it }
            if (!file.exists()) return null
            return BitmapFactory.decodeFile(file.path)?.also { stills[key] = it }
        }
        if (ElementCatalog.isGif(key)) return gifFrame(key, file, layerTimeUs)
        val anim = anims[key] ?: load(file)?.also { anims[key] = it } ?: return null
        val frame = (layerTimeUs.coerceAtLeast(0) % anim.durationUs) / FRAME_US
        if (frame != anim.shownFrame) {
            anim.bitmap.eraseColor(0)
            anim.drawable.progress = (frame * FRAME_US).toFloat() / anim.durationUs
            anim.drawable.draw(anim.canvas)
            anim.shownFrame = frame
        }
        return anim.bitmap
    }

    private fun gifFrame(key: String, file: File, layerTimeUs: Long): Bitmap? {
        val gif = gifs[key] ?: run {
            if (key in badGifs || !file.exists()) return null
            val d = runCatching { GifDecoder(file.readBytes()) }.getOrNull() ?: run { badGifs.add(key); return null }
            val raw = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
            val k = minOf(1f, maxSide.toFloat() / max(d.width, d.height))
            val out = if (k < 1f) Bitmap.createBitmap((d.width * k).roundToInt().coerceAtLeast(1), (d.height * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888) else raw
            Gif(d, raw, out).also { gifs[key] = it }
        }
        val d = gif.decoder
        var t = (layerTimeUs.coerceAtLeast(0) / 1000) % d.durationMs
        var i = 0
        while (i < d.frameCount - 1 && t >= d.delayMs(i)) { t -= d.delayMs(i); i++ }
        if (i != gif.shown) {
            val px = d.render(i)
            gif.raw.setPixels(px, 0, d.width, 0, 0, d.width, d.height)
            if (gif.raw !== gif.bitmap) {
                gif.bitmap.eraseColor(0)
                Canvas(gif.bitmap).drawBitmap(gif.raw, null, android.graphics.Rect(0, 0, gif.bitmap.width, gif.bitmap.height), null)
            }
            gif.shown = i
        }
        return gif.bitmap
    }

    private fun load(file: File): Anim? {
        if (!file.exists()) return null
        val composition = runCatching { LottieCompositionFactory.fromJsonStringSync(file.readText(), file.name).value }.getOrNull() ?: return null
        val b = composition.bounds
        if (b.width() <= 0 || b.height() <= 0) return null
        val scale = maxSide.toFloat() / max(b.width(), b.height())
        val bitmap = Bitmap.createBitmap((b.width() * scale).roundToInt().coerceAtLeast(1), (b.height() * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val drawable = LottieDrawable().apply {
            setComposition(composition)
            setBounds(0, 0, bitmap.width, bitmap.height)
        }
        return Anim(drawable, bitmap, (composition.duration * 1000).toLong().coerceAtLeast(FRAME_US))
    }

    private companion object {
        const val FRAME_US = 33_333L
    }
}
