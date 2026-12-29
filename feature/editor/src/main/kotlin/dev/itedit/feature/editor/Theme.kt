package dev.itedit.feature.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * App look (Cinema Reel): warm film-black surfaces, warm off-white text and one amber accent, so text reads crisp
 * with strong contrast. Titles use the system serif; body and labels stay Roboto with tighter tracking, centred in
 * their line box so icons and labels line up.
 */
@Composable
fun ITEditTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val accent = Personalization.accent(context)
    val dark = when (Personalization.mode(context)) {
        Personalization.MODE_DARK -> true
        Personalization.MODE_LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        // Edge-to-edge picks status/navigation bar icon colours from the system theme; follow the app's own mode instead.
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    MaterialTheme(colorScheme = (if (dark) Colors else LightColors).withAccent(accent, dark), typography = Type, shapes = Shapes, content = content)
}

/** Settings > Personalization: the app's accent colour, remembered between launches. */
internal object Personalization {
    val accents = listOf(
        "Amber" to Color(0xFFFFB347), "Teal" to Color(0xFF6FD8C9), "Sky" to Color(0xFF8AB4FF),
        "Rose" to Color(0xFFFF8AB8), "Lime" to Color(0xFF9BE37F), "Violet" to Color(0xFFC3A1FF),
    )
    private var index by mutableIntStateOf(-1)
    private var modeIndex by mutableIntStateOf(-1)
    const val MODE_SYSTEM = 0
    const val MODE_DARK = 1
    const val MODE_LIGHT = 2

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("personalization", Context.MODE_PRIVATE)

    fun selected(context: Context): Int {
        if (index < 0) index = prefs(context).getInt("accent", 0).coerceIn(accents.indices)
        return index
    }

    fun mode(context: Context): Int {
        if (modeIndex < 0) modeIndex = prefs(context).getInt("mode", MODE_SYSTEM).coerceIn(MODE_SYSTEM, MODE_LIGHT)
        return modeIndex
    }

    fun setMode(context: Context, mode: Int) {
        modeIndex = mode
        prefs(context).edit().putInt("mode", mode).apply()
    }

    fun accent(context: Context) = accents[selected(context)].second

    fun select(context: Context, i: Int) {
        index = i
        prefs(context).edit().putInt("accent", i).apply()
    }
}

private fun androidx.compose.material3.ColorScheme.withAccent(accent: Color, dark: Boolean) = when {
    !dark -> copy(
        primary = lerp(accent, Color.Black, 0.45f),
        onPrimary = Color.White,
        primaryContainer = lerp(Color.White, accent, 0.45f),
        onPrimaryContainer = Color(0xFF241400),
    )
    accent == Color(0xFFFFB347) -> this
    else -> copy(
        primary = accent,
        onPrimary = Color(0xFF101010),
        primaryContainer = lerp(Color(0xFF0A0807), accent, 0.3f),
        onPrimaryContainer = lerp(accent, Color.White, 0.6f),
    )
}

private val LightColors = lightColorScheme(
    secondary = Color(0xFF5A4E42),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEADFD0),
    onSecondaryContainer = Color(0xFF2A1F14),
    tertiary = Color(0xFF00796B),
    error = Color(0xFFD32F2F),
    onError = Color.White,
    background = Color(0xFFFAF5EC),
    onBackground = Color(0xFF1A1410),
    surface = Color(0xFFFAF5EC),
    onSurface = Color(0xFF1A1410),
    surfaceVariant = Color(0xFFE9E0D2),
    onSurfaceVariant = Color(0xFF5C5043),
    surfaceDim = Color(0xFFE0D7C8),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4EEE3),
    surfaceContainer = Color(0xFFEFE8DB),
    surfaceContainerHigh = Color(0xFFE9E1D3),
    surfaceContainerHighest = Color(0xFFE2DACB),
    outline = Color(0xFF857868),
    outlineVariant = Color(0xFFD3C8B7),
)

/** The red used for every delete action. */
internal val DeleteRed = Color(0xFFFF4D4F)

private val Colors = darkColorScheme(
    primary = Color(0xFFFFB347),
    onPrimary = Color(0xFF1A1004),
    primaryContainer = Color(0xFF4A3410),
    onPrimaryContainer = Color(0xFFFFE0B0),
    secondary = Color(0xFFD9CDBB),
    onSecondary = Color(0xFF241A10),
    secondaryContainer = Color(0xFF3A2F26),
    onSecondaryContainer = Color(0xFFF0E4D2),
    tertiary = Color(0xFF6FD8C9),
    onTertiary = Color(0xFF00201C),
    error = DeleteRed,
    onError = Color.White,
    background = Color(0xFF0A0807),
    onBackground = Color(0xFFF5EBDD),
    surface = Color(0xFF0A0807),
    onSurface = Color(0xFFF5EBDD),
    surfaceVariant = Color(0xFF2A211B),
    onSurfaceVariant = Color(0xFFB9AD9C),
    surfaceDim = Color(0xFF0A0807),
    surfaceBright = Color(0xFF3A3029),
    surfaceContainerLowest = Color(0xFF050403),
    surfaceContainerLow = Color(0xFF120E0B),
    surfaceContainer = Color(0xFF1A1411),
    surfaceContainerHigh = Color(0xFF241C17),
    surfaceContainerHighest = Color(0xFF2E241D),
    outline = Color(0xFF8D826F),
    outlineVariant = Color(0xFF2F261F),
)

/** Sheets get 26dp top corners (film look); other shapes keep Material defaults. */
private val Shapes = Shapes(extraLarge = RoundedCornerShape(26.dp))

private val Centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun TextStyle.crisp(weight: FontWeight, tracking: TextUnit) =
    copy(fontWeight = weight, letterSpacing = tracking, lineHeightStyle = Centered)

private val Base = Typography()

/** Cinema Reel: titles in the system serif (offline, no download); Arabic falls back to the system Arabic face. */
private fun TextStyle.serif(weight: FontWeight, tracking: TextUnit) = copy(fontFamily = FontFamily.Serif, fontWeight = weight, letterSpacing = tracking, lineHeightStyle = Centered)

private val Type = Typography(
    displayLarge = Base.displayLarge.serif(FontWeight.SemiBold, (-0.5).sp),
    displayMedium = Base.displayMedium.serif(FontWeight.SemiBold, (-0.4).sp),
    displaySmall = Base.displaySmall.serif(FontWeight.SemiBold, (-0.3).sp),
    headlineLarge = Base.headlineLarge.serif(FontWeight.SemiBold, (-0.3).sp),
    headlineMedium = Base.headlineMedium.serif(FontWeight.SemiBold, (-0.2).sp),
    headlineSmall = Base.headlineSmall.serif(FontWeight.SemiBold, (-0.1).sp),
    titleLarge = Base.titleLarge.serif(FontWeight.SemiBold, (-0.1).sp),
    titleMedium = Base.titleMedium.crisp(FontWeight.SemiBold, 0.sp),
    titleSmall = Base.titleSmall.crisp(FontWeight.SemiBold, 0.sp),
    bodyLarge = Base.bodyLarge.crisp(FontWeight.Normal, 0.15.sp),
    bodyMedium = Base.bodyMedium.crisp(FontWeight.Normal, 0.1.sp),
    bodySmall = Base.bodySmall.crisp(FontWeight.Normal, 0.15.sp),
    labelLarge = Base.labelLarge.crisp(FontWeight.SemiBold, 0.1.sp),
    labelMedium = Base.labelMedium.crisp(FontWeight.Medium, 0.2.sp),
    labelSmall = Base.labelSmall.crisp(FontWeight.Medium, 0.2.sp),
)
