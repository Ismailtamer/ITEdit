package dev.itedit.feature.editor

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One quick action on a clip (P3-06b). */
internal data class QuickAction(val glyph: String, val label: String, val run: () -> Unit)

/** Glyph that marks a delete action; it is drawn as the red X ([DeleteMark]). */
internal const val DELETE_GLYPH = "⌫"

/**
 * A tool's icon ([AppIcons]), the red X for a delete, or the glyph as text when no icon fits, in a fixed [size] box
 * so every label below sits on one line.
 */
@Composable
internal fun ToolGlyph(glyph: String, label: String, size: Dp, tint: Color = LocalContentColor.current) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val icon = AppIcons.of(glyph, label)
        when {
            glyph == DELETE_GLYPH -> DeleteMark(size * 0.82f)
            icon != null -> Icon(icon, contentDescription = null, Modifier.size(size), tint = tint)
            else -> Text(glyph, color = tint, fontSize = (size.value * 0.7f).sp, maxLines = 1)
        }
    }
}

/**
 * The small bubble over the timeline while a clip is selected (VN style): the everyday actions in one tap, plus
 * "More" for the full list.
 */
@Composable
internal fun QuickBubble(actions: List<QuickAction>, modifier: Modifier = Modifier) {
    // A small arrow folds the bubble down to itself; the toolbar below keeps the full list of tools.
    var collapsed by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.primary)
            .border(1.dp, Color(0x33000000), RoundedCornerShape(18.dp))
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
            .then(if (collapsed) Modifier else Modifier.horizontalScroll(rememberScrollState()))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (collapsed) "▴" else "▾", color = BubbleInk, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { collapsed = !collapsed }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
        if (!collapsed) for (a in actions) {
            Column(
                Modifier.width(66.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = a.run).padding(vertical = 6.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                ToolGlyph(a.glyph, a.label, 22.dp, BubbleInk)
                Text(
                    a.label, color = BubbleInk, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val BubbleInk = Color(0xFF1A1300)

/**
 * Multi-select (CapCut/VN style): a count with All / Captions / Done over the bubble of batch actions. While it
 * shows, taps and long-presses on the timeline pick or unpick clips and captions.
 */
@Composable
internal fun MultiSelectBar(
    count: Int,
    actions: List<QuickAction>,
    onAll: () -> Unit,
    onAllCaptions: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (count == 0) "Tap clips to select" else "$count selected",
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge.tabular(),
            )
            TextButton(onClick = onAll) { Text("All in lane") }
            TextButton(onClick = onAllCaptions) { Text("All captions") }
            TextButton(onClick = onDone) { Text("Done") }
        }
        if (count > 0) QuickBubble(actions)
    }
}

/** Every action for the selected clip, in groups, as a grid of icon tiles (long-press or "More"). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun QuickActionSheet(title: String, groups: List<Pair<String, List<QuickAction>>>, onDismiss: () -> Unit) {
    StudioSheetFrame(title = title, onDismiss = onDismiss) {
            for ((name, actions) in groups) {
                if (actions.isEmpty()) continue
                Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (a in actions) {
                        Column(
                            Modifier.width(82.dp).clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .clickable { onDismiss(); a.run() }.padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                ToolGlyph(a.glyph, a.label, 22.dp)
                            }
                            Text(a.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
    }
}
