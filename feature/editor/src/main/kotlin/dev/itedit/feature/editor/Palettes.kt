package dev.itedit.feature.editor

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * A complete colour theme: dark and light surfaces plus its own accent. Cinema Reel (index 0) keeps the hand-tuned
 * schemes in Theme.kt; the others are generated from a few colours so surfaces, text and outlines stay in tune.
 */
internal class Palette(val name: String, val accent: Color, val darkBg: Color, val darkText: Color, val lightBg: Color, val lightText: Color, val tertiary: Color)

internal val Palettes = listOf(
    Palette("Cinema Reel", Color(0xFFFFB347), Color(0xFF0A0807), Color(0xFFF5EBDD), Color(0xFFFAF5EC), Color(0xFF1A1410), Color(0xFF6FD8C9)),
    Palette("Midnight", Color(0xFF8AB4FF), Color(0xFF070A12), Color(0xFFE6ECF8), Color(0xFFF3F6FC), Color(0xFF10151F), Color(0xFFFFB347)),
    Palette("Forest", Color(0xFF9BE37F), Color(0xFF060B08), Color(0xFFE4F0E6), Color(0xFFF2F8F2), Color(0xFF101A12), Color(0xFFFFB347)),
    Palette("Plum", Color(0xFFC3A1FF), Color(0xFF0C070E), Color(0xFFF3E6F6), Color(0xFFFAF3FB), Color(0xFF1C1020), Color(0xFFFF8AB8)),
    Palette("Graphite", Color(0xFF6FD8C9), Color(0xFF0B0B0C), Color(0xFFEDEDED), Color(0xFFF7F7F7), Color(0xFF161616), Color(0xFFFFB347)),
)

private fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t)

internal fun Palette.darkScheme(): ColorScheme = darkColorScheme(
    primary = accent, onPrimary = Color(0xFF101010),
    primaryContainer = mix(darkBg, accent, 0.3f), onPrimaryContainer = mix(accent, Color.White, 0.6f),
    secondary = mix(darkText, darkBg, 0.15f), onSecondary = darkBg,
    secondaryContainer = mix(darkBg, darkText, 0.15f), onSecondaryContainer = darkText,
    tertiary = tertiary, onTertiary = Color(0xFF101010),
    error = DeleteRed, onError = Color.White,
    background = darkBg, onBackground = darkText, surface = darkBg, onSurface = darkText,
    surfaceVariant = mix(darkBg, darkText, 0.12f), onSurfaceVariant = mix(darkText, darkBg, 0.3f),
    surfaceDim = darkBg, surfaceBright = mix(darkBg, darkText, 0.17f),
    surfaceContainerLowest = mix(darkBg, Color.Black, 0.4f), surfaceContainerLow = mix(darkBg, darkText, 0.04f),
    surfaceContainer = mix(darkBg, darkText, 0.07f), surfaceContainerHigh = mix(darkBg, darkText, 0.11f),
    surfaceContainerHighest = mix(darkBg, darkText, 0.15f),
    outline = mix(darkBg, darkText, 0.5f), outlineVariant = mix(darkBg, darkText, 0.14f),
)

internal fun Palette.lightScheme(): ColorScheme = lightColorScheme(
    primary = mix(accent, Color.Black, 0.45f), onPrimary = Color.White,
    primaryContainer = mix(Color.White, accent, 0.45f), onPrimaryContainer = Color(0xFF241400),
    secondary = mix(lightText, lightBg, 0.3f), onSecondary = Color.White,
    secondaryContainer = mix(lightBg, lightText, 0.1f), onSecondaryContainer = lightText,
    tertiary = mix(tertiary, Color.Black, 0.45f), onTertiary = Color.White,
    error = Color(0xFFD32F2F), onError = Color.White,
    background = lightBg, onBackground = lightText, surface = lightBg, onSurface = lightText,
    surfaceVariant = mix(lightBg, lightText, 0.09f), onSurfaceVariant = mix(lightText, lightBg, 0.3f),
    surfaceDim = mix(lightBg, lightText, 0.12f), surfaceBright = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = mix(lightBg, lightText, 0.03f),
    surfaceContainer = mix(lightBg, lightText, 0.06f), surfaceContainerHigh = mix(lightBg, lightText, 0.09f),
    surfaceContainerHighest = mix(lightBg, lightText, 0.12f),
    outline = mix(lightBg, lightText, 0.55f), outlineVariant = mix(lightBg, lightText, 0.18f),
)

/** Corner feel: 0 Sharp, 1 Classic (Cinema Reel default), 2 Round. */
internal val CornerStyles = listOf("Sharp", "Classic", "Round")

internal fun cornerShapes(style: Int) = when (style) {
    0 -> Shapes(RoundedCornerShape(2.dp), RoundedCornerShape(4.dp), RoundedCornerShape(6.dp), RoundedCornerShape(8.dp), RoundedCornerShape(14.dp))
    2 -> Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(14.dp), RoundedCornerShape(20.dp), RoundedCornerShape(28.dp), RoundedCornerShape(34.dp))
    else -> Shapes(extraLarge = RoundedCornerShape(26.dp))
}
