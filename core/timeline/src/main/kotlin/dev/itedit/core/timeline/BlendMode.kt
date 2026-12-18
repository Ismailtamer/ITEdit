package dev.itedit.core.timeline

/**
 * Layer blend modes (P2-05d). Media3's compositor only does alpha-over, so each mode is turned into a per-pixel
 * color and alpha on the layer itself (`BlendMath`): exact over grey layers and over white (multiply) or
 * black (screen) backgrounds, close elsewhere. Add, Lighten, Darken, Overlay, Soft Light and Hard Light are
 * approximations built from those two (no backdrop access without a custom Media3 compositor).
 */
enum class BlendMode(val label: String) {
    NORMAL("Normal"),
    /** Lightens: black disappears. For light leaks, fire, sparks and other footage shot on black. */
    SCREEN("Screen"),
    /** Darkens: white disappears. For textures, ink, paper and line art on white. */
    MULTIPLY("Multiply"),
    /** Adds light like Screen; exact over black. */
    ADD("Add"),
    LIGHTEN("Lighten"),
    DARKEN("Darken"),
    /** Contrast modes: dark layer areas multiply, light areas screen (exact over white/black/grey only). */
    OVERLAY("Overlay"),
    SOFT_LIGHT("Soft Light"),
    HARD_LIGHT("Hard Light"),
}
