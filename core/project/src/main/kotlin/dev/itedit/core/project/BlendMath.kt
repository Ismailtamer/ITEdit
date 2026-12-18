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
    /** Shader kinds shared with `core:media` BlendEffect: 0 normal, 1 screen, 2 multiply, 3 contrast (hard light). */
    fun kind(mode: BlendMode): Int = when (mode) {
        BlendMode.NORMAL -> 0
        BlendMode.SCREEN, BlendMode.ADD, BlendMode.LIGHTEN -> 1
        BlendMode.MULTIPLY, BlendMode.DARKEN -> 2
        BlendMode.OVERLAY, BlendMode.SOFT_LIGHT, BlendMode.HARD_LIGHT -> 3
    }

    /** How far the contrast kind pushes the layer away from neutral grey (1 = hard light). */
    fun strength(mode: BlendMode): Float = when (mode) {
        BlendMode.OVERLAY -> 0.75f
        BlendMode.SOFT_LIGHT -> 0.5f
        else -> 1f
    }

    fun layerPixel(mode: BlendMode, r: Float, g: Float, b: Float, a: Float): FloatArray = when (kind(mode)) {
        0 -> floatArrayOf(r, g, b, a)
        1 -> screen(r, g, b, a)
        2 -> multiply(r, g, b, a)
        else -> {
            // Hard light: dark layer pixels multiply by 2c, light ones screen by 2c - 1. Strength softens c first.
            val k = strength(mode)
            val tr = 0.5f + (r - 0.5f) * k
            val tg = 0.5f + (g - 0.5f) * k
            val tb = 0.5f + (b - 0.5f) * k
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            if (lum < 0.5f) multiply((2 * tr).coerceIn(0f, 1f), (2 * tg).coerceIn(0f, 1f), (2 * tb).coerceIn(0f, 1f), a)
            else screen((2 * tr - 1).coerceIn(0f, 1f), (2 * tg - 1).coerceIn(0f, 1f), (2 * tb - 1).coerceIn(0f, 1f), a)
        }
    }

    private fun screen(r: Float, g: Float, b: Float, a: Float): FloatArray {
        val m = maxOf(r, g, b)
        return if (m <= 1e-5f) floatArrayOf(0f, 0f, 0f, 0f) else floatArrayOf(r / m, g / m, b / m, a * m)
    }

    private fun multiply(r: Float, g: Float, b: Float, a: Float): FloatArray {
        val m = minOf(r, g, b)
        val alpha = 1f - m
        return if (alpha <= 1e-5f) floatArrayOf(0f, 0f, 0f, 0f) else floatArrayOf((r - m) / alpha, (g - m) / alpha, (b - m) / alpha, a * alpha)
    }

    /** Alpha-over of a straight-alpha [layer] onto opaque [bg] (what the compositor does), for tests. */
    fun over(layer: FloatArray, bg: FloatArray): FloatArray =
        FloatArray(3) { bg[it] * (1f - layer[3]) + layer[it] * layer[3] }
}
