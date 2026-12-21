package dev.itedit.feature.editor

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * App look: near-black neutral surfaces, near-white text and one amber accent (the quick bubble's colour), so text
 * reads crisp with strong contrast. Type is Roboto with tighter tracking and heavier labels, centred in its line box
 * so icons and labels line up.
 */
@Composable
fun ITEditTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Type, shapes = StudioShapes, content = content)
}

/** Consistent corner geometry across buttons, cards, sheets, dialogs and chips. */
private val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** The red used for every delete action. */
internal val DeleteRed = Color(0xFFFF4D4F)

/** Shared spacing & touch-target tokens so every sheet, panel and editor aligns consistently. */
internal object StudioSpacing {
    val SheetHorizontal = 16.dp
    val SheetBottom = 20.dp
    val Section = 12.dp
    val Item = 8.dp
    val Tight = 4.dp
    val TouchTarget = 48.dp
}

/** Shared corner radii tokens. */
internal object StudioRadii {
    val Chip = 16.dp
    val Card = 12.dp
    val Badge = 6.dp
}

/** Shared text style that respects Arabic/RTL and mixed-script content direction per line. */
@Composable
internal fun bidiTextStyle(base: TextStyle = MaterialTheme.typography.bodyMedium): TextStyle =
    base.copy(textDirection = TextDirection.Content)

/** Tabular numerals so timecodes, percentages and slider readouts never jitter horizontally. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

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
    background = Color(0xFF0B0C0F),
    onBackground = Color(0xFFF8F9FB),
    surface = Color(0xFF0B0C0F),
    onSurface = Color(0xFFF8F9FB),
    surfaceVariant = Color(0xFF282B33),
    onSurfaceVariant = Color(0xFFD0D5DD),
    surfaceDim = Color(0xFF0B0C0F),
    surfaceBright = Color(0xFF363A45),
    surfaceContainerLowest = Color(0xFF07080A),
    surfaceContainerLow = Color(0xFF14151A),
    surfaceContainer = Color(0xFF191B21),
    surfaceContainerHigh = Color(0xFF23262F),
    surfaceContainerHighest = Color(0xFF2E323D),
    outline = Color(0xFF949AA6),
    outlineVariant = Color(0xFF454A58),
)

private val Centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun TextStyle.crisp(weight: FontWeight, tracking: TextUnit) =
    copy(fontWeight = weight, letterSpacing = tracking, lineHeightStyle = Centered)

private val Base = Typography()

private val Type = Typography(
    displayLarge = Base.displayLarge.crisp(FontWeight.Bold, (-0.5).sp),
    displayMedium = Base.displayMedium.crisp(FontWeight.Bold, (-0.4).sp),
    displaySmall = Base.displaySmall.crisp(FontWeight.SemiBold, (-0.3).sp),
    headlineLarge = Base.headlineLarge.crisp(FontWeight.Bold, (-0.3).sp),
    headlineMedium = Base.headlineMedium.crisp(FontWeight.SemiBold, (-0.2).sp),
    headlineSmall = Base.headlineSmall.crisp(FontWeight.SemiBold, (-0.1).sp),
    titleLarge = Base.titleLarge.crisp(FontWeight.Bold, (-0.15).sp),
    titleMedium = Base.titleMedium.crisp(FontWeight.SemiBold, (-0.05).sp),
    titleSmall = Base.titleSmall.crisp(FontWeight.SemiBold, 0.sp),
    bodyLarge = Base.bodyLarge.crisp(FontWeight.Normal, 0.1.sp),
    bodyMedium = Base.bodyMedium.crisp(FontWeight.Normal, 0.08.sp),
    bodySmall = Base.bodySmall.crisp(FontWeight.Medium, 0.12.sp),
    labelLarge = Base.labelLarge.crisp(FontWeight.SemiBold, 0.08.sp),
    labelMedium = Base.labelMedium.crisp(FontWeight.SemiBold, 0.15.sp),
    labelSmall = Base.labelSmall.crisp(FontWeight.SemiBold, 0.18.sp),
)
