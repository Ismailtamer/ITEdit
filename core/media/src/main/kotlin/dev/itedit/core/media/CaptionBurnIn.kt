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
import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.SubtitleStyle

/** Captions to burn into an export: cues with word timings in timeline time, their track style and the loaded font. */
data class BurnInCaptions(val cues: List<CaptionWords.Cue>, val style: SubtitleStyle, val typeface: Typeface?, val speakerFaces: Map<String, Typeface> = emptyMap())

/**
 * Draws the active caption into a transparent frame-sized bitmap with [CaptionRenderer], the same code as the editor
 * preview. The bitmap is redrawn only when the caption's picture changes (new cue or a word animation step).
 */
@OptIn(UnstableApi::class)
internal class CaptionOverlay(
    private val captions: BurnInCaptions,
    private val width: Int,
    private val height: Int,
) : BitmapOverlay() {

    private val sorted = captions.cues.sortedBy { it.startUs }
    private val empty: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val bitmap: Bitmap by lazy { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    private val renderer = CaptionRenderer()
    private var last: Any? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val cue = sorted.firstOrNull { presentationTimeUs >= it.startUs && presentationTimeUs < it.endUs } ?: return empty
        val sig = renderer.signature(cue, captions.style, presentationTimeUs)
        if (sig != last) {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            renderer.draw(canvas, width, height, cue, captions.style, presentationTimeUs, cue.look?.fontKey?.let { captions.speakerFaces[it] } ?: captions.typeface)
            last = sig
        }
        return bitmap
    }

    companion object {
        fun effect(captions: BurnInCaptions, width: Int, height: Int) =
            OverlayEffect(listOf<TextureOverlay>(CaptionOverlay(captions, width, height)))
    }
}
