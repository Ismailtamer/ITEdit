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

/** One subtitle track's cues with word timings in timeline time, its track style, loaded font and per-speaker fonts. */
data class BurnInCaptionLayer(
    val cues: List<CaptionWords.Cue>,
    val style: SubtitleStyle,
    val typeface: Typeface?,
    val speakerFaces: Map<String, Typeface> = emptyMap(),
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
        speakerFaces: Map<String, Typeface> = emptyMap(),
    ) : this(listOf(BurnInCaptionLayer(cues, style, typeface, speakerFaces)), BilingualMode.SINGLE)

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
        val speakerFaces: Map<String, Typeface>,
    )

    private val sortedLayers = captions.layers.map { layer ->
        SortedLayer(layer.cues.sortedBy { it.startUs }, layer.style, layer.typeface, layer.speakerFaces)
    }
    private val empty: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val bitmap: Bitmap by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    private val renderer = CaptionRenderer()
    private var last: Any? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val active = sortedLayers.map { layer ->
            val cue = findActiveCue(layer.cues, presentationTimeUs)
            val face = cue?.look?.fontKey?.let { layer.speakerFaces[it] } ?: layer.typeface
            CaptionRenderLayer(cue, layer.style, face)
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

    /** Binary search for the cue covering [timeUs] in a list sorted by `startUs`. */
    private fun findActiveCue(cues: List<CaptionWords.Cue>, timeUs: Long): CaptionWords.Cue? {
        var lo = 0
        var hi = cues.lastIndex
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startUs <= timeUs) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate < 0) return null
        val cue = cues[candidate]
        return if (timeUs < cue.endUs) cue else null
    }

    companion object {
        fun effect(captions: BurnInCaptions, width: Int, height: Int) =
            OverlayEffect(listOf<TextureOverlay>(CaptionOverlay(captions, width, height)))
    }
}
