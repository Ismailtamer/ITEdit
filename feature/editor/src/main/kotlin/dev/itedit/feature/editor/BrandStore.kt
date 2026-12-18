package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import com.caverock.androidsvg.SVG
import dev.itedit.core.project.BrandCredit
import dev.itedit.core.project.BrandKit
import dev.itedit.core.project.BrandLogo
import dev.itedit.core.project.Branding
import java.io.File
import java.util.UUID

/**
 * The brand kit (P3-08a) in app storage: `files/brand/kit.json` and one PNG per logo in `files/brand/logos`.
 * Shared by every project. Logo files stay when a logo leaves the kit, so projects that use it keep drawing it.
 * Call off the main thread.
 */
internal class BrandStore(context: Context) {
    private val appContext = context.applicationContext
    private val dir get() = File(appContext.filesDir, "brand").apply { mkdirs() }
    private val logoDir get() = File(dir, "logos").apply { mkdirs() }
    private val kitFile get() = File(dir, "kit.json")

    fun kit(): BrandKit = runCatching { Branding.decode(kitFile.readText()) }.getOrDefault(BrandKit())

    fun save(kit: BrandKit) {
        val tmp = File(dir, "kit.json.tmp")
        tmp.writeText(Branding.encode(kit))
        tmp.renameTo(kitFile)
    }

    /** The logo picture for [key], or null when its file is gone. */
    fun logo(key: String): Bitmap? = synchronized(cache) {
        cache.get(key) ?: File(logoDir, "$key.png").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }?.also { cache.put(key, it) }
    }

    /**
     * Copies a picked PNG/JPG/WebP/SVG into the kit as a PNG (long side at most [MAX_SIDE]; SVGs are drawn at that
     * size). Returns the new logo and the main colors found in it. Throws with a plain reason.
     */
    fun importLogo(uri: Uri): Pair<BrandLogo, List<Int>> {
        val resolver = appContext.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Logo"
        val svg = name.endsWith(".svg", true) || resolver.getType(uri) == "image/svg+xml"
        val bitmap = if (svg) {
            val doc = resolver.openInputStream(uri)?.use { SVG.getFromInputStream(it) } ?: error("Couldn't read the file")
            val w = doc.documentWidth.takeIf { it > 0 } ?: doc.documentViewBox?.width() ?: 1f
            val h = doc.documentHeight.takeIf { it > 0 } ?: doc.documentViewBox?.height() ?: 1f
            val scale = MAX_SIDE / maxOf(w, h)
            Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { b ->
                doc.setDocumentWidth(b.width.toFloat())
                doc.setDocumentHeight(b.height.toFloat())
                doc.renderToCanvas(Canvas(b))
            }
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val long = maxOf(info.size.width, info.size.height)
                if (long > MAX_SIDE) decoder.setTargetSize(info.size.width * MAX_SIDE / long, info.size.height * MAX_SIDE / long)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val key = UUID.randomUUID().toString()
        File(logoDir, "$key.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        synchronized(cache) { cache.put(key, bitmap) }
        val logo = BrandLogo(key, name.substringBeforeLast('.'), Branding.defaultStyle(key, bitmap.width.toFloat() / bitmap.height))
        return logo to palette(bitmap)
    }

    /** Copies a picked video/image into the kit (picker access ends with the app), replacing the old credit. */
    fun importCredit(uri: Uri): BrandCredit {
        val resolver = appContext.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Credit"
        val ext = name.substringAfterLast('.', "mp4").take(5)
        val file = File(dir, "credit.${UUID.randomUUID().toString().take(8)}.$ext")
        try {
            resolver.openInputStream(uri)?.use { i -> file.outputStream().use { i.copyTo(it) } } ?: error("Couldn't read the file")
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        dir.listFiles { f -> f.name.startsWith("credit.") && f != file }?.forEach { it.delete() }
        return BrandCredit(file.name, name.substringBeforeLast('.'))
    }

    fun creditFile(credit: BrandCredit): File? = File(dir, credit.file).takeIf { it.isFile }

    /** Main colors of [bitmap], read from a small copy. */
    private fun palette(bitmap: Bitmap): List<Int> {
        val small = Bitmap.createScaledBitmap(bitmap, 64, 64, true)
        try {
            val px = IntArray(64 * 64)
            small.getPixels(px, 0, 64, 0, 0, 64, 64)
            return Branding.palette(px)
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    private companion object {
        const val MAX_SIDE = 1024
        const val MAX_CACHED_LOGOS = 24
        val cache = LruCache<String, Bitmap>(MAX_CACHED_LOGOS)
    }
}
