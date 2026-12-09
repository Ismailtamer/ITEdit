package dev.itedit.core.project

import dev.itedit.core.timeline.ChromaKey
import kotlin.math.hypot

/**
 * The chroma-key math (P2-05b), mirrored exactly by the GLSL in `core:media` so it can be unit-tested here.
 * Colors are 0..1 RGB; the distance is measured in the CbCr plane so shadows on the screen still key.
 */
object ChromaMath {
    fun cbcr(r: Float, g: Float, b: Float): Pair<Float, Float> =
        (-0.1687f * r - 0.3313f * g + 0.5f * b) to (0.5f * r - 0.4187f * g - 0.0813f * b)

    fun keyRgb(key: ChromaKey): FloatArray =
        floatArrayOf(((key.color shr 16) and 0xFF) / 255f, ((key.color shr 8) and 0xFF) / 255f, (key.color and 0xFF) / 255f)

    /** Alpha kept for a pixel: 0 on the key color, 1 far from it, smooth in between. */
    fun alpha(key: ChromaKey, r: Float, g: Float, b: Float): Float {
        val k = keyRgb(key)
        val (kb, kr) = cbcr(k[0], k[1], k[2])
        val (pb, pr) = cbcr(r, g, b)
        val d = hypot(pb - kb, pr - kr)
        val lo = key.similarity * 0.5f
        val hi = lo + key.smoothness * 0.5f + 1e-4f
        val x = ((d - lo) / (hi - lo)).coerceIn(0f, 1f)
        return x * x * (3 - 2 * x)
    }
}
