package dev.itedit.core.project

import kotlinx.serialization.Serializable

/**
 * Ghost echo: a big, soft, see-through copy of the text behind it, fading in and out with the text and drifting
 * slowly. [scale] is how many times bigger than the text (0 = off); [dx]/[dy] move it as a fraction of the text box;
 * [blur] is a fraction of the text height; [drift] is extra growth over the whole text, as a fraction of [scale].
 */
@Serializable
data class Echo(
    val scale: Float = 0f,
    val opacity: Float = 0.25f,
    val blur: Float = 0.04f,
    val dx: Float = -0.15f,
    val dy: Float = -0.45f,
    val drift: Float = 0.15f,
) {
    val isOn: Boolean get() = scale > 0f && opacity > 0f

    companion object {
        val PRESETS: List<Pair<String, Echo>> = listOf(
            "Ghost" to Echo(scale = 2.5f),
            "Big ghost" to Echo(scale = 4f, opacity = 0.18f, blur = 0.08f, dx = 0f, dy = -0.3f),
            "Close echo" to Echo(scale = 1.4f, opacity = 0.35f, blur = 0.03f, dx = 0.05f, dy = -0.2f, drift = 0.1f),
            "Soft haze" to Echo(scale = 2f, opacity = 0.3f, blur = 0.15f, dx = 0f, dy = 0f, drift = 0.05f),
        )
    }
}

/** Pure maths of [Echo]. */
object EchoMath {
    private const val FADE_US = 400_000L

    /** Opacity at [localUs] of a text [clipUs] long: fades in and out over 0.4 s (or a third of a short text). */
    fun alpha(e: Echo, localUs: Long, clipUs: Long): Float {
        if (!e.isOn || clipUs <= 0) return 0f
        val fade = minOf(FADE_US, clipUs / 3).coerceAtLeast(1)
        val inn = (localUs.toFloat() / fade).coerceIn(0f, 1f)
        val out = ((clipUs - localUs).toFloat() / fade).coerceIn(0f, 1f)
        return e.opacity.coerceIn(0f, 1f) * minOf(inn, out)
    }

    /** Size of the echo at [localUs]: [Echo.scale], growing by [Echo.drift] of itself over the clip. */
    fun scale(e: Echo, localUs: Long, clipUs: Long): Float =
        e.scale * (1f + e.drift * (if (clipUs <= 0) 0f else (localUs.toFloat() / clipUs).coerceIn(0f, 1f)))
}
