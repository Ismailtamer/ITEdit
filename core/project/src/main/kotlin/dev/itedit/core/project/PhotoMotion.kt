package dev.itedit.core.project

import dev.itedit.core.timeline.CameraMove
import dev.itedit.core.timeline.KenBurns
import dev.itedit.core.timeline.Parallax
import dev.itedit.core.timeline.SubjectZoom
import dev.itedit.core.timeline.ViewRect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * Photo motion math (P3-07), shared by the renderer (`PhotoMotionEffects` in `core:media`) and the animated preset
 * tiles. Progress is the clip's linear time fraction 0..1; easing is applied here.
 */
object PhotoMotionMath {

    /** Ken Burns starting points: the user picks one, then can edit its start and end windows. */
    enum class KenBurnsPreset(val label: String, val start: ViewRect, val end: ViewRect) {
        ZOOM_IN("Zoom in", ViewRect(), ViewRect(zoom = 1.3f)),
        ZOOM_OUT("Zoom out", ViewRect(zoom = 1.3f), ViewRect()),
        PAN_LEFT("Pan left", ViewRect(0.6f, 0.5f, 1.25f), ViewRect(0.4f, 0.5f, 1.25f)),
        PAN_RIGHT("Pan right", ViewRect(0.4f, 0.5f, 1.25f), ViewRect(0.6f, 0.5f, 1.25f)),
        PAN_UP("Pan up", ViewRect(0.5f, 0.6f, 1.25f), ViewRect(0.5f, 0.4f, 1.25f)),
        PAN_DOWN("Pan down", ViewRect(0.5f, 0.4f, 1.25f), ViewRect(0.5f, 0.6f, 1.25f)),
        ZOOM_IN_LEFT("Zoom left", ViewRect(), ViewRect(0.35f, 0.5f, 1.45f)),
        ZOOM_IN_RIGHT("Zoom right", ViewRect(), ViewRect(0.65f, 0.5f, 1.45f)),
        ZOOM_IN_TOP("Zoom top", ViewRect(), ViewRect(0.5f, 0.32f, 1.5f)),
        DIAGONAL("Diagonal", ViewRect(0.35f, 0.35f, 1.4f), ViewRect(0.65f, 0.65f, 1.4f)),
        REVEAL("Reveal", ViewRect(0.5f, 0.4f, 2f), ViewRect()),
        PUNCH("Punch in", ViewRect(), ViewRect(0.5f, 0.45f, 1.8f));

        fun motion(): KenBurns = KenBurns(start, end)
    }

    /** [r] with its center moved so the window stays inside the picture. */
    fun clamp(r: ViewRect): ViewRect {
        val h = 0.5f / r.zoom
        return ViewRect(r.cx.coerceIn(h, 1 - h), r.cy.coerceIn(h, 1 - h), r.zoom)
    }

    /** The view window at [progress]. Zoom moves evenly in log space so it doesn't seem to speed up as it nears. */
    fun viewAt(kb: KenBurns, progress: Float): ViewRect {
        val e = kb.easing.apply(progress.coerceIn(0f, 1f))
        val a = clamp(kb.start)
        val b = clamp(kb.end)
        val zoom = exp(ln(a.zoom) + (ln(b.zoom) - ln(a.zoom)) * e).coerceIn(ViewRect.MIN_ZOOM, ViewRect.MAX_ZOOM)
        return clamp(ViewRect(lerp(a.cx, b.cx, e).coerceIn(0f, 1f), lerp(a.cy, b.cy, e).coerceIn(0f, 1f), zoom))
    }

    /** Ken Burns as one [LayerTransform]: the window's center lands on the frame center, scaled by its zoom. */
    fun kenBurnsTransform(kb: KenBurns, progress: Float): LayerTransform {
        val v = viewAt(kb, progress)
        return LayerTransform(v.zoom, (0.5f - v.cx) * v.zoom, (0.5f - v.cy) * v.zoom)
    }

    /**
     * How one layer is placed in the frame: scaled by [scale] about the frame center, then moved by [dx], [dy]
     * (fractions of the frame, y down). A layer point p (0..1) lands at `(p - 0.5) * scale + 0.5 + (dx, dy)`.
     */
    data class LayerTransform(val scale: Float, val dx: Float, val dy: Float) {
        /** Where frame point [x], [y] samples the layer (the inverse); used by the shader and the tiles. */
        fun sample(x: Float, y: Float): Pair<Float, Float> = ((x - 0.5f - dx) / scale + 0.5f) to ((y - 0.5f - dy) / scale + 0.5f)

        /** True when the scaled, moved layer still covers the whole frame. */
        val coversFrame: Boolean get() = 0.5f * scale - abs(dx) >= 0.5f - EPS && 0.5f * scale - abs(dy) >= 0.5f - EPS
    }

    /** Camera position for a parallax move at eased progress [e]: sideways x, y (-1..1) and dolly (0..1). */
    data class Camera(val x: Float, val y: Float, val dolly: Float)

    fun camera(move: CameraMove, e: Float): Camera {
        val u = e * 2 - 1
        val turn = (2 * PI * e).toFloat()
        return when (move) {
            CameraMove.DOLLY_IN, CameraMove.VERTIGO -> Camera(0f, 0f, e)
            CameraMove.DOLLY_OUT -> Camera(0f, 0f, 1 - e)
            CameraMove.PAN_LEFT -> Camera(-u, 0f, 0f)
            CameraMove.PAN_RIGHT -> Camera(u, 0f, 0f)
            CameraMove.RISE -> Camera(0f, -u, 0f)
            CameraMove.DESCEND -> Camera(0f, u, 0f)
            CameraMove.ORBIT -> Camera(sin(turn), -0.5f * cos(turn), 0.2f)
            CameraMove.SWAY -> Camera(sin(turn), 0f, 0.1f)
            CameraMove.PUSH_SLIDE -> Camera(0.6f * u, 0f, e)
        }
    }

    /**
     * Transforms for layers at [depths] (0 far .. 1 near, back to front) at clip [progress]. Nearer layers move
     * more; the [Parallax.focus] depth stays put. Every layer is overscanned by the same amount so no layer edge
     * ever enters the frame at any point of the move.
     */
    fun layerTransforms(p: Parallax, depths: List<Float>, progress: Float): List<LayerTransform> {
        val raw = rawTransforms(p, depths, p.easing.apply(progress.coerceIn(0f, 1f)))
        val over = overscan(p, depths)
        return raw.map { LayerTransform(it.scale * over, it.dx, it.dy) }
    }

    /** The overscan that keeps every layer covering the frame over the whole move (sampled densely). */
    fun overscan(p: Parallax, depths: List<Float>): Float {
        var need = 1f
        for (i in 0..OVERSCAN_STEPS) {
            for (t in rawTransforms(p, depths, i.toFloat() / OVERSCAN_STEPS)) {
                need = maxOf(need, (1 + 2 * abs(t.dx)) / t.scale, (1 + 2 * abs(t.dy)) / t.scale)
            }
        }
        return need * (1 + EDGE_MARGIN)
    }

    private fun rawTransforms(p: Parallax, depths: List<Float>, e: Float): List<LayerTransform> {
        val cam = camera(p.move, e)
        val s = p.strength
        return depths.map { d0 ->
            val d = d0 - p.focus
            val scale = if (p.move == CameraMove.VERTIGO) {
                // Dolly zoom: the focus layer stays the same size while the rest stretch away from it.
                1 + cam.dolly * s * VERTIGO_SCALE * d
            } else {
                1 + cam.dolly * s * (DOLLY_BASE + DOLLY_DEPTH * d0)
            }
            LayerTransform(scale.coerceAtLeast(0.2f), -cam.x * s * SHIFT * d, -cam.y * s * SHIFT * d)
        }
    }

    /**
     * Subject zoom (P3-07b): transforms for [background, subject] at clip [progress]. The background stays; the subject
     * scales about its own center ([cx], [cy], 0..1, y down), which therefore doesn't move.
     */
    fun subjectTransforms(z: SubjectZoom, cx: Float, cy: Float, progress: Float): List<LayerTransform> {
        val e = z.easing.apply(progress.coerceIn(0f, 1f))
        val a = if (z.reverse) z.zoom else 1f
        val b = if (z.reverse) 1f else z.zoom
        val s = exp(ln(a) + (ln(b) - ln(a)) * e)
        return listOf(LayerTransform(1f, 0f, 0f), LayerTransform(s, (cx - 0.5f) * (1 - s), (cy - 0.5f) * (1 - s)))
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private const val EPS = 1e-4f
    private const val OVERSCAN_STEPS = 48
    private const val EDGE_MARGIN = 0.01f
    /** Sideways travel of the nearest layer at full strength, as a fraction of the frame. */
    private const val SHIFT = 0.12f
    private const val DOLLY_BASE = 0.08f
    private const val DOLLY_DEPTH = 0.3f
    private const val VERTIGO_SCALE = 0.45f
}
