package dev.itedit.core.media

import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import dev.itedit.core.project.RenderPlan.Segment

/**
 * Places picture-in-picture layers (P2-05). Media3's compositor draws the first input on top and takes timing
 * from it, so inputs are the overlay lanes top-first, then the main track last; every lane runs the full length
 * (RenderPlan pads them). Output size is the main track's size.
 *
 * Layer props are evaluated at the frame's composition time (= timeline time): position in NDC (y down in our
 * model), scale relative to "fit inside the frame", rotation, and opacity. Outside its clips a layer is hidden.
 */
@OptIn(UnstableApi::class)
internal class LayerCompositorSettings(
    /** Overlay lanes, top-most first. Input id i < size is lane i; input id == size is the main track. */
    private val lanes: List<List<Segment>>,
) : VideoCompositorSettings {
    private val items: List<List<Pair<Long, Segment.Item>>> = lanes.map { lane ->
        var t = 0L
        lane.mapNotNull { seg -> (if (seg is Segment.Item) t to seg else null).also { t += seg.durationUs } }
    }
    private val clocks = HashMap<Segment.Item, SourceClock>()

    @Volatile private var sizes: List<Size> = emptyList()

    override fun getOutputSize(inputSizes: List<Size>): Size {
        sizes = inputSizes
        return inputSizes.getOrNull(lanes.size) ?: inputSizes.last()
    }

    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
        if (inputId >= lanes.size) return DEFAULT
        val hit = items[inputId].lastOrNull { (start, item) -> presentationTimeUs >= start && presentationTimeUs < start + item.durationUs }
            ?: return HIDDEN
        val item = hit.second
        val clock = synchronized(clocks) { clocks.getOrPut(item) { SourceClock(item) } }
        val src = clock.sourceUs(presentationTimeUs)
        val p = item.props
        val fit = fitScale(inputId)
        val s = p.scale.at(src) * fit
        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(p.x.at(src), -p.y.at(src))
            .setScale(s, s)
            .setRotationDegrees(-p.rotation.at(src))
            .setAlphaScale(p.opacity.at(src).coerceIn(0f, 1f))
            .build()
    }

    /** Scale that makes layer [inputId] fit inside the output frame (overlays are drawn at pixel size). */
    private fun fitScale(inputId: Int): Float {
        val all = sizes
        val layer = all.getOrNull(inputId) ?: return 1f
        val out = all.getOrNull(lanes.size) ?: return 1f
        if (layer.width <= 0 || layer.height <= 0) return 1f
        return minOf(out.width.toFloat() / layer.width, out.height.toFloat() / layer.height)
    }

    private companion object {
        val DEFAULT: OverlaySettings = StaticOverlaySettings.Builder().build()
        val HIDDEN: OverlaySettings = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
    }
}
