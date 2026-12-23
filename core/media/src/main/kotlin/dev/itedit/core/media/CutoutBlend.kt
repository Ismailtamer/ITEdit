package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.ObjectSelect
import dev.itedit.core.timeline.Cutout

/** Colour match for a cut-out dropped into another shot: measures both pictures and sets the gain and bias. */
object CutoutBlend {
    /**
     * [cutout] with its colour match aimed at the picture [base] shows at [baseUs]: the subject's colours (the layer's
     * frame at [layerUs], weighted by the matte) are moved towards that picture's overall colour balance. Slow.
     */
    fun matchTo(
        context: Context, cutout: Cutout, layer: MediaRef, layerUri: Uri, layerUs: Long,
        base: MediaRef, baseUri: Uri, baseUs: Long,
    ): Cutout? {
        val matte = CutoutMattes.load(context, cutout.matteId) ?: return null
        val a = FrameGrabber.still(context, layer, layerUri, layerUs, matte.side) ?: return null
        val b = FrameGrabber.still(context, base, baseUri, baseUs, matte.side) ?: return null
        val at = CutoutMath.frameAt(layerUs, matte.startUs, matte.stepUs, matte.count)
        val n = matte.side * matte.side
        val weight = FloatArray(n) { CutoutMath.alpha((matte.data[at.index * n + it].toInt() and 255) / 255f, cutout) }
        val (gain, bias) = CutoutMath.matchGainBias(
            ObjectSelect.weightedStats(CutoutMattes.pixels(a), weight),
            ObjectSelect.weightedStats(CutoutMattes.pixels(b), null),
        )
        return cutout.copy(matchGain = gain, matchBias = bias, match = if (cutout.match > 0f) cutout.match else 0.7f)
    }
}
