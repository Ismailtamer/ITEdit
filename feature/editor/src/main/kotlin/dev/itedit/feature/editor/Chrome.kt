package dev.itedit.feature.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (enabled) DeleteRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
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
    destructive: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val shape = CircleShape
    val springSpec = spring<Color>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    val bg by animateColorAsState(
        when {
            !enabled -> c.surfaceContainerHigh.copy(alpha = 0.6f)
            selected -> c.primary
            destructive -> DeleteRed.copy(alpha = 0.14f)
            else -> c.surfaceContainerHigh
        },
        animationSpec = springSpec,
        label = "pillBg",
    )
    val border by animateColorAsState(
        when {
            !enabled -> c.outlineVariant.copy(alpha = 0.4f)
            selected -> c.primary
            destructive -> DeleteRed.copy(alpha = 0.55f)
            else -> c.outlineVariant.copy(alpha = 0.85f)
        },
        animationSpec = springSpec,
        label = "pillBorder",
    )
    val fg by animateColorAsState(
        when {
            !enabled -> c.onSurface.copy(alpha = 0.38f)
            selected -> c.onPrimary
            destructive -> DeleteRed
            else -> c.onSurface
        },
        animationSpec = springSpec,
        label = "pillFg",
    )
    val isSelected = selected
    Row(
        Modifier.minimumInteractiveComponentSize()
            .height(36.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .semantics { this.selected = isSelected }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (leading != null) CompositionLocalProvider(LocalContentColor provides fg, content = leading)
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Percent from a count, clamped to 0..100. */
internal fun percentOf(done: Int, total: Int): Int = if (total <= 0) 0 else (done * 100 / total).coerceIn(0, 100)

/**
 * A long job's progress: what is happening on the left, the percentage on the right, and the bar underneath.
 * A null [percent] means the step can't be measured, so the bar moves without a number.
 */
@Composable
internal fun ProgressLine(label: String, percent: Int?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (percent != null) {
                Text(
                    "$percent%", Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (percent != null) {
            LinearProgressIndicator(
                progress = { percent.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                strokeCap = StrokeCap.Round,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                strokeCap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Shared bottom-sheet scaffold for studio tools: opens fully expanded, respects IME & navigation bars,
 * optionally scrolls the body cleanly, and pins primary actions in [footer] so CTAs never clip off-screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSheetFrame(
    title: String,
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    onReset: (() -> Unit)? = null,
    resetLabel: String = "Reset",
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = StudioSpacing.SheetHorizontal),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = StudioSpacing.Item),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                headerActions?.invoke(this)
                if (onReset != null) {
                    TextButton(onClick = onReset) { Text(resetLabel) }
                }
            }
            val bodyMod = if (scrollable) {
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            } else {
                Modifier.weight(1f, fill = false)
            }
            Column(
                bodyMod.fillMaxWidth().padding(bottom = if (footer == null) StudioSpacing.SheetBottom else StudioSpacing.Item),
                verticalArrangement = Arrangement.spacedBy(StudioSpacing.Item),
                content = content,
            )
            if (footer != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(
                    Modifier.fillMaxWidth().padding(top = StudioSpacing.Item, bottom = StudioSpacing.SheetBottom),
                    verticalArrangement = Arrangement.spacedBy(StudioSpacing.Item),
                    content = footer,
                )
            }
        }
    }
}

/** Standard 48dp+ interactive action row for sheets and menus. */
@Composable
internal fun SheetActionRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        destructive -> DeleteRed
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = StudioSpacing.TouchTarget)
            .clip(RoundedCornerShape(StudioRadii.Card))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = StudioSpacing.Item, vertical = StudioSpacing.Item),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (destructive) DeleteRed.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, (if (destructive) DeleteRed else MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
        }
        Column(Modifier.weight(1f)) {
            Text(label, color = tint, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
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
