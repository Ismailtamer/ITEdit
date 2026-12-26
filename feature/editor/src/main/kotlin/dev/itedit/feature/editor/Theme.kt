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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * App look: near-black neutral surfaces, near-white text and one amber accent (the quick bubble's colour), so text
 * reads crisp with strong contrast. Type is Roboto with tighter tracking and heavier labels, centred in its line box
 * so icons and labels line up.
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
    MaterialTheme(colorScheme = (if (dark) Colors else LightColors).withAccent(accent, dark), typography = Type, content = content)
}

/** Settings > Personalization: the app's accent colour, remembered between launches. */
internal object Personalization {
    val accents = listOf(
        "Amber" to Color(0xFFFFC247), "Teal" to Color(0xFF6FD8C9), "Sky" to Color(0xFF8AB4FF),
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
        onPrimaryContainer = Color(0xFF201600),
    )
    accent == Color(0xFFFFC247) -> this
    else -> copy(
        primary = accent,
        onPrimary = Color(0xFF101010),
        primaryContainer = lerp(Color(0xFF0D0E11), accent, 0.3f),
        onPrimaryContainer = lerp(accent, Color.White, 0.6f),
    )
}

private val LightColors = lightColorScheme(
    secondary = Color(0xFF4A5568),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE3EE),
    onSecondaryContainer = Color(0xFF16202E),
    tertiary = Color(0xFF00796B),
    error = Color(0xFFD32F2F),
    onError = Color.White,
    background = Color(0xFFF7F8FA),
    onBackground = Color(0xFF14161A),
    surface = Color(0xFFF7F8FA),
    onSurface = Color(0xFF14161A),
    surfaceVariant = Color(0xFFE2E5EA),
    onSurfaceVariant = Color(0xFF454A52),
    surfaceDim = Color(0xFFDADDE2),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F3F6),
    surfaceContainer = Color(0xFFEBEEF2),
    surfaceContainerHigh = Color(0xFFE4E7EC),
    surfaceContainerHighest = Color(0xFFDDE0E6),
    outline = Color(0xFF737880),
    outlineVariant = Color(0xFFC6CAD1),
)

/** The red used for every delete action. */
internal val DeleteRed = Color(0xFFFF4D4F)

private val Colors = darkColorScheme(
    primary = Color(0xFFFFC247),
    onPrimary = Color(0xFF1A1300),
    primaryContainer = Color(0xFF4A3800),
    onPrimaryContainer = Color(0xFFFFE3A6),
    secondary = Color(0xFFB9C6DC),
    onSecondary = Color(0xFF16202E),
    secondaryContainer = Color(0xFF323B49),
    onSecondaryContainer = Color(0xFFE3EAF5),
    tertiary = Color(0xFF6FD8C9),
    onTertiary = Color(0xFF00201C),
    error = DeleteRed,
    onError = Color.White,
    background = Color(0xFF0D0E11),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF0D0E11),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF2A2D33),
    onSurfaceVariant = Color(0xFFC9CDD4),
    surfaceDim = Color(0xFF0D0E11),
    surfaceBright = Color(0xFF34373D),
    surfaceContainerLowest = Color(0xFF08090B),
    surfaceContainerLow = Color(0xFF141519),
    surfaceContainer = Color(0xFF181A1E),
    surfaceContainerHigh = Color(0xFF222429),
    surfaceContainerHighest = Color(0xFF2C2F35),
    outline = Color(0xFF8B9099),
    outlineVariant = Color(0xFF3D4148),
)

private val Centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun TextStyle.crisp(weight: FontWeight, tracking: TextUnit) =
    copy(fontWeight = weight, letterSpacing = tracking, lineHeightStyle = Centered)

private val Base = Typography()

private val Type = Typography(
    displayLarge = Base.displayLarge.crisp(FontWeight.SemiBold, (-0.5).sp),
    displayMedium = Base.displayMedium.crisp(FontWeight.SemiBold, (-0.4).sp),
    displaySmall = Base.displaySmall.crisp(FontWeight.SemiBold, (-0.3).sp),
    headlineLarge = Base.headlineLarge.crisp(FontWeight.SemiBold, (-0.3).sp),
    headlineMedium = Base.headlineMedium.crisp(FontWeight.SemiBold, (-0.2).sp),
    headlineSmall = Base.headlineSmall.crisp(FontWeight.SemiBold, (-0.1).sp),
    titleLarge = Base.titleLarge.crisp(FontWeight.SemiBold, (-0.1).sp),
    titleMedium = Base.titleMedium.crisp(FontWeight.SemiBold, 0.sp),
    titleSmall = Base.titleSmall.crisp(FontWeight.SemiBold, 0.sp),
    bodyLarge = Base.bodyLarge.crisp(FontWeight.Normal, 0.15.sp),
    bodyMedium = Base.bodyMedium.crisp(FontWeight.Normal, 0.1.sp),
    bodySmall = Base.bodySmall.crisp(FontWeight.Normal, 0.15.sp),
    labelLarge = Base.labelLarge.crisp(FontWeight.SemiBold, 0.1.sp),
    labelMedium = Base.labelMedium.crisp(FontWeight.Medium, 0.2.sp),
    labelSmall = Base.labelSmall.crisp(FontWeight.Medium, 0.2.sp),
)
