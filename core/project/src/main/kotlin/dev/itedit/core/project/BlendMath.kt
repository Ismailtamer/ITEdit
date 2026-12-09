package dev.itedit.core.project

import dev.itedit.core.timeline.BlendMode

/**
 * Turns a blend mode into a straight-alpha layer pixel for an alpha-over compositor (P2-05d). Same formulas as
 * the GLSL in `core:media` BlendEffect.
 *
 * - Screen: alpha = max channel, color = layer / alpha. Over a background b this gives b * (1 - a) + layer,
 *   which equals screen (1 - (1 - b)(1 - layer)) for grey layers and over black.
 * - Multiply: alpha = 1 - min channel, color = (layer - min) / alpha. This gives b * min + (layer - min), which
 *   equals multiply (b * layer) for grey layers and over white.
 */
object BlendMath {
    fun layerPixel(mode: BlendMode, r: Float, g: Float, b: Float, a: Float): FloatArray = when (mode) {
        BlendMode.NORMAL -> floatArrayOf(r, g, b, a)
        BlendMode.SCREEN -> {
            val m = maxOf(r, g, b)
            if (m <= 1e-5f) floatArrayOf(0f, 0f, 0f, 0f) else floatArrayOf(r / m, g / m, b / m, a * m)
        }
        BlendMode.MULTIPLY -> {
            val m = minOf(r, g, b)
            val alpha = 1f - m
            if (alpha <= 1e-5f) floatArrayOf(0f, 0f, 0f, 0f) else floatArrayOf((r - m) / alpha, (g - m) / alpha, (b - m) / alpha, a * alpha)
        }
    }

    /** Alpha-over of a straight-alpha [layer] onto opaque [bg] (what the compositor does), for tests. */
    fun over(layer: FloatArray, bg: FloatArray): FloatArray =
        FloatArray(3) { bg[it] * (1f - layer[3]) + layer[it] * layer[3] }
}
