package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dev.itedit.core.project.DepthLayers
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Parallax
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Depth layers for 2.5D parallax (P3-07), kept in app storage per media item: the raw depth map once per photo
 * (the slow part), and one set of layer PNGs per layer count and depth direction. Renderer and editor both read
 * from here, so preview and export use the same layers.
 */
object ParallaxLayers {
    /** Longest side of the layer pictures: sharp in 1080p/4K exports without using much memory. */
    private const val MAX_SIDE = 1920

    /** [center] is set for subject-zoom layers only (the subject's center, 0..1, y down). */
    class Loaded(val depths: List<Float>, val bitmaps: List<Bitmap>, val center: Pair<Float, Float>? = null)

    private fun root(context: Context, mediaId: String) =
        File(context.filesDir, "parallax/" + mediaId.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    private fun setDir(context: Context, mediaId: String, layers: Int, flip: Boolean) =
        File(root(context, mediaId), "$layers${if (flip) "f" else ""}")

    fun ready(context: Context, mediaId: String, p: Parallax): Boolean =
        File(setDir(context, mediaId, p.layers, p.flipDepth), META).isFile

    /** The layers (back to front) with their depths, scaled to at most [maxSide]; null when not built yet. */
    fun load(context: Context, mediaId: String, p: Parallax, maxSide: Int = MAX_SIDE): Loaded? = runCatching {
        val dir = setDir(context, mediaId, p.layers, p.flipDepth)
        val depths = File(dir, META).readText().split(',').map { it.trim().toFloat() }
        val bitmaps = depths.indices.map { i ->
            val file = File(dir, "layer$i.png")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / maxSide).coerceAtLeast(1))
            }
            BitmapFactory.decodeFile(file.path, opts) ?: error("Unreadable layer")
        }
        Loaded(depths, bitmaps)
    }.getOrNull()

    /**
     * Makes the layers for [media] if needed: runs the depth model once (cached), then splits and inpaints.
     * Heavy (seconds): call off the main thread. [estimator] is only opened when the depth map isn't cached.
     */
    fun build(context: Context, media: MediaRef, uri: Uri, p: Parallax, estimator: () -> DepthEstimator) {
        if (ready(context, media.id, p)) return
        val photo = FrameGrabber.still(context, media, uri, 0, MAX_SIDE)?.let {
            if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false).also { _ -> it.recycle() }
        } ?: error("Couldn't read the photo")
        val w = photo.width
        val h = photo.height
        val argb = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        val depthFile = File(root(context, media.id), DEPTH)
        val (raw, dw, dh) = readDepth(depthFile) ?: estimator().use { it.estimate(photo) }.also { writeDepth(depthFile, it) }
        photo.recycle()
        val near = DepthLayers.nearness(raw, dw, dh, p.flipDepth).let { if (dw == w && dh == h) it else DepthLayers.resample(it, dw, dh, w, h) }
        val layers = DepthLayers.build(argb, near, w, h, p.layers)
        val dir = setDir(context, media.id, p.layers, p.flipDepth).apply { mkdirs() }
        layers.forEachIndexed { i, layer ->
            val bmp = Bitmap.createBitmap(layer.argb, w, h, Bitmap.Config.ARGB_8888)
            File(dir, "layer$i.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
        // Written last: its presence marks a complete set.
        File(dir, META).writeText(layers.joinToString(",") { it.depth.toString() })
    }

    /** Removes everything made for [mediaId]. */
    fun clear(context: Context, mediaId: String) {
        root(context, mediaId).deleteRecursively()
    }

    private fun readDepth(f: File): DepthEstimator.DepthMap? = runCatching {
        DataInputStream(f.inputStream().buffered()).use { s ->
            val w = s.readInt()
            val h = s.readInt()
            DepthEstimator.DepthMap(FloatArray(w * h) { s.readFloat() }, w, h)
        }
    }.getOrNull()

    private fun writeDepth(f: File, d: DepthEstimator.DepthMap) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".part")
        DataOutputStream(tmp.outputStream().buffered()).use { s ->
            s.writeInt(d.width)
            s.writeInt(d.height)
            d.values.forEach(s::writeFloat)
        }
        tmp.renameTo(f)
    }

    private const val META = "depths.txt"
    private const val DEPTH = "depth.f32"
}
