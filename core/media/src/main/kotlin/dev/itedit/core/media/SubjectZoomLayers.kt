package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dev.itedit.core.project.DepthLayers
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.SubjectLayers
import java.io.File

/**
 * The two pictures behind subject zoom (P3-07b), kept in app storage per matte: the photo with the subject area filled
 * from its surroundings, and the subject alone with a soft edge. Renderer and editor read the same files. Not part of
 * project archives; without them the photo plays unchanged.
 */
object SubjectZoomLayers {
    private const val MAX_SIDE = 1920

    private fun dir(context: Context, matteId: String) =
        File(context.filesDir, "subject/" + matteId.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    fun ready(context: Context, matteId: String): Boolean = File(dir(context, matteId), META).isFile

    /** Background first, then subject; null when not built on this device. */
    fun load(context: Context, matteId: String, maxSide: Int = MAX_SIDE): ParallaxLayers.Loaded? = runCatching {
        val d = dir(context, matteId)
        val (cx, cy) = File(d, META).readText().split(',').map { it.trim().toFloat() }
        val bitmaps = listOf("layer0.png", "layer1.png").map { name ->
            val file = File(d, name)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / maxSide).coerceAtLeast(1))
            }
            BitmapFactory.decodeFile(file.path, opts) ?: error("Unreadable layer")
        }
        ParallaxLayers.Loaded(listOf(0f, 1f), bitmaps, cx to cy)
    }.getOrNull()

    /** Splits [media] with the stored matte [matteId]. Heavy (seconds): call off the main thread. */
    fun build(context: Context, media: MediaRef, uri: Uri, matteId: String) {
        if (ready(context, matteId)) return
        val matte = CutoutMattes.load(context, matteId) ?: error("Subject not found. Pick it again.")
        val photo = FrameGrabber.still(context, media, uri, 0, MAX_SIDE)?.let { raw ->
            // The grabber only subsamples by powers of two, so bring big photos down to MAX_SIDE to bound memory.
            val k = MAX_SIDE.toFloat() / maxOf(raw.width, raw.height)
            val sized = if (k < 1f) Bitmap.createScaledBitmap(raw, (raw.width * k).toInt().coerceAtLeast(1), (raw.height * k).toInt().coerceAtLeast(1), true) else raw
            if (sized !== raw) raw.recycle()
            if (sized.config == Bitmap.Config.ARGB_8888) sized else sized.copy(Bitmap.Config.ARGB_8888, false).also { sized.recycle() }
        } ?: error("Couldn't read the photo")
        val w = photo.width
        val h = photo.height
        val argb = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        photo.recycle()
        val side = matte.side
        val small = FloatArray(side * side) { (matte.data[it].toInt() and 255) / 255f }
        val split = SubjectLayers.split(argb, DepthLayers.resample(small, side, side, w, h), w, h)
            ?: error("Nothing found there. Pick the subject again.")
        val out = dir(context, matteId).apply { mkdirs() }
        listOf(split.background, split.subject).forEachIndexed { i, px ->
            val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            File(out, "layer$i.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
        // Written last: its presence marks a complete set.
        File(out, META).writeText("${split.cx},${split.cy}")
    }

    private const val META = "center.txt"
}
