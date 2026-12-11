package dev.itedit.core.media

import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SingleColorLut
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import dev.itedit.core.project.ColorGrade
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.project.CubeLut

/** Per-clip color effects (P2-04): one matrix for the sliders, the LUT, then the vignette. Preview = export. */
@OptIn(UnstableApi::class)
internal object ColorEffects {

    fun video(item: Segment.Item, luts: (String) -> CubeLut?, hdr: Boolean = false): List<Effect> {
        val color = item.color
        val animated = item.props.colorAnimated
        if (color.isIdentity && !animated) return emptyList()
        val out = mutableListOf<Effect>()
        if (animated) {
            // Keyframed sliders (P2-13): the matrix follows the clip's source time.
            val clock = SourceClock(item)
            out += RgbMatrix { t, _ -> ColorGrade.matrix(item.props.colorAt(color, clock.sourceUs(t))) }
        } else if (color.hasMatrix) {
            val m = ColorGrade.matrix(color)
            out += RgbMatrix { _, _ -> m }
        }
        // Exposure, tone, HSL and curve (N-28) as one generated LUT, before the look LUT.
        // Media3 LUTs and bitmap vignettes are SDR only: skipped when keeping HDR (N-41).
        if (hdr) return out
        ColorGrade.toneLut(color)?.let { out += SingleColorLut.createFromCube(it.toArgbCube()) }
        if (color.hasLut) {
            color.lut?.let(luts)?.let { out += SingleColorLut.createFromCube(it.toArgbCube(color.lutIntensity)) }
        }
        if (color.vignette > 0f) out += OverlayEffect(listOf<TextureOverlay>(VignetteOverlay(color.vignette)))
        return out
    }
}

/** A black, frame-sized radial mask made once when the frame size is known. */
@OptIn(UnstableApi::class)
internal class VignetteOverlay(private val strength: Float) : BitmapOverlay() {
    private var bitmap: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private var settings = StaticOverlaySettings.Builder().build()

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        // Quarter resolution is plenty for a smooth gradient; the overlay is stretched over the frame.
        val w = (videoSize.width / 4).coerceAtLeast(2)
        val h = (videoSize.height / 4).coerceAtLeast(2)
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ny = y * 2f / (h - 1) - 1f
            for (x in 0 until w) {
                val a = ColorGrade.vignetteAlpha(x * 2f / (w - 1) - 1f, ny, strength)
                pixels[y * w + x] = (Math.round(a * 255f) shl 24)
            }
        }
        bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        // Overlays are drawn at their pixel size relative to the frame; scale the small mask up to cover it.
        settings = StaticOverlaySettings.Builder()
            .setScale(videoSize.width.toFloat() / w, videoSize.height.toFloat() / h)
            .build()
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
}
