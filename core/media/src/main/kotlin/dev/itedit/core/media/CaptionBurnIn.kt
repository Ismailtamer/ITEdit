package dev.itedit.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle

/** One subtitle track's cues with word timings in timeline time, its track style and its loaded font. */
data class BurnInCaptionLayer(
    val cues: List<CaptionWords.Cue>,
    val style: SubtitleStyle,
    val typeface: Typeface?,
)

/** Captions to burn into an export: up to 2 simultaneous layers and their [BilingualMode] layout. */
data class BurnInCaptions(
    val layers: List<BurnInCaptionLayer>,
    val bilingualMode: BilingualMode = BilingualMode.STACKED_BOTTOM,
) {
    constructor(
        cues: List<CaptionWords.Cue>,
        style: SubtitleStyle,
        typeface: Typeface?,
    ) : this(listOf(BurnInCaptionLayer(cues, style, typeface)), BilingualMode.SINGLE)

    val hasAnyCues: Boolean get() = layers.any { it.cues.isNotEmpty() }
}

/**
 * Draws the active caption layer(s) into a transparent frame-sized bitmap with [CaptionRenderer.drawLayers], the exact
 * same code as the editor preview. The bitmap is redrawn only when any visible layer's picture changes (new cue or a
 * word animation step).
 */
@OptIn(UnstableApi::class)
internal class CaptionOverlay(
    private val captions: BurnInCaptions,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {

    private data class SortedLayer(
        val cues: List<CaptionWords.Cue>,
        val style: SubtitleStyle,
        val typeface: Typeface?,
    )

    private val sortedLayers = captions.layers.map { layer ->
        SortedLayer(layer.cues.sortedBy { it.startUs }, layer.style, layer.typeface)
    }
    private val empty: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val bitmap: Bitmap by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    private val renderer = CaptionRenderer()
    private var last: Any? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val active = sortedLayers.map { layer ->
            val cue = layer.cues.firstOrNull { presentationTimeUs >= it.startUs && presentationTimeUs < it.endUs }
            CaptionRenderLayer(cue, layer.style, layer.typeface)
        }
        if (active.none { it.cue != null }) {
            last = null
            return empty
        }
        val sig = renderer.signatureLayers(active, captions.bilingualMode, presentationTimeUs)
        if (sig != last) {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            renderer.drawLayers(canvas, width, height, active, captions.bilingualMode, presentationTimeUs)
            last = sig
        }
        return bitmap
    }

    companion object {
        fun effect(captions: BurnInCaptions, width: Int, height: Int) =
            OverlayEffect(listOf<TextureOverlay>(CaptionOverlay(captions, width, height)))
    }
}
