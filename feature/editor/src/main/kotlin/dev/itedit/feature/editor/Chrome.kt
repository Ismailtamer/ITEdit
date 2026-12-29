package dev.itedit.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The delete mark used everywhere: a white X on a red disc, readable on dark panels and on the amber bubble. */
@Composable
internal fun DeleteMark(size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(DeleteRed, CircleShape), contentAlignment = Alignment.Center) {
        Icon(TrackIcons.Close, contentDescription = null, Modifier.size(size * 0.7f), tint = Color.White)
    }
}

/** A text button for deleting: red X plus red label. */
@Composable
internal fun DeleteButton(label: String = "Delete", enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        DeleteMark(18.dp)
        Text(" $label", color = if (enabled) DeleteRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}

/**
 * One compact toolbar pill: same height, type and padding for every toggle and action, so a row of them lines up.
 * [selected] fills it with the accent (a toggle that is on).
 */
@Composable
internal fun ToolPill(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val fg = when {
        !enabled -> c.onSurface.copy(alpha = 0.38f)
        selected -> c.onPrimary
        else -> c.onSurface
    }
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.pressScale(source).height(32.dp).clip(shape)
            .background(if (selected) c.primary else c.surfaceContainerHigh)
            .border(1.dp, if (selected) c.primary else c.outlineVariant, shape)
            .clickable(source, LocalIndication.current, enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leading != null) CompositionLocalProvider(LocalContentColor provides fg, content = leading)
        Text(label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/**
 * Springy press feedback: the control dips slightly while a finger is down. Skipped when the phone's animations are
 * turned off (Settings > Accessibility > Remove animations), so it respects reduced motion. Pass the same [source] to clickable.
 */
@Composable
internal fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val context = LocalContext.current
    val animated = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    val scale by animateFloatAsState(
        if (pressed && animated) 0.94f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Percent from a count, clamped to 0..100. */
internal fun percentOf(done: Int, total: Int): Int = if (total <= 0) 0 else (done * 100 / total).coerceIn(0, 100)

/** Time-based guess for a step that can't be measured: climbs fast, then slows, and never passes 95 before it ends. */
internal fun estimatedPercent(elapsedMs: Long): Int = (95 * (1 - kotlin.math.exp(-elapsedMs / 20_000.0))).toInt()

/**
 * A long job's progress: what is happening on the left, the percentage on the right, and the bar underneath.
 * A null [percent] means the step can't be measured, so it shows a clearly marked estimate ("about N%").
 */
@Composable
internal fun ProgressLine(label: String, percent: Int?, modifier: Modifier = Modifier) {
    var guess by remember { mutableStateOf(0) }
    if (percent == null) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            val start = System.currentTimeMillis()
            while (true) {
                guess = estimatedPercent(System.currentTimeMillis() - start)
                kotlinx.coroutines.delay(500)
            }
        }
    }
    val shown = percent ?: guess
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            run {
                Text(
                    if (percent != null) "$shown%" else "about $shown%", Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        LinearProgressIndicator(progress = { shown.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

/** Frame-shape picker: one orange pill showing the active ratio; the menu names each social format. */
@Composable
internal fun RatioMenu(active: dev.itedit.core.project.AspectRatio, hasOriginal: Boolean, onPick: (dev.itedit.core.project.AspectRatio) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        ToolPill(active.label, { open = true }, selected = true)
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (a in dev.itedit.core.project.AspectRatio.entries.filter { it != dev.itedit.core.project.AspectRatio.ORIGINAL || hasOriginal }) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (a == active) "✓ ${a.label} · ${ratioName(a)}" else "${a.label} · ${ratioName(a)}") },
                    onClick = { open = false; onPick(a) },
                )
            }
        }
    }
}

private fun ratioName(a: dev.itedit.core.project.AspectRatio) = when (a) {
    dev.itedit.core.project.AspectRatio.LANDSCAPE_16_9 -> "YouTube, Facebook"
    dev.itedit.core.project.AspectRatio.PORTRAIT_9_16 -> "Reel, TikTok, Shorts"
    dev.itedit.core.project.AspectRatio.SQUARE_1_1 -> "Instagram, Facebook post"
    dev.itedit.core.project.AspectRatio.PORTRAIT_4_5 -> "Instagram portrait"
    dev.itedit.core.project.AspectRatio.CINEMA_235 -> "Cinema"
    dev.itedit.core.project.AspectRatio.ORIGINAL -> "Source clip"
}
