package dev.itedit.feature.editor

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateMapOf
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
import dev.itedit.core.timeline.QuickSuggest

/** One quick action on a clip (P3-06b). */
internal data class QuickAction(val glyph: String, val label: String, val run: () -> Unit)

/**
 * How often each quick action is used per kind of selection (clip, caption, song...), kept on the device so the
 * bubble can suggest the tools the user reaches for most. Counts only; nothing leaves the phone.
 */
internal class QuickUsage(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("quick_usage", Context.MODE_PRIVATE)
    private val counts = mutableStateMapOf<String, Int>().apply { prefs.all.forEach { (k, v) -> if (v is Int) put(k, v) } }

    private fun key(kind: String, label: String) = "$kind|$label"

    private fun hit(kind: String, label: String) {
        val n = (counts[key(kind, label)] ?: 0) + 1
        counts[key(kind, label)] = n
        prefs.edit().putInt(key(kind, label), n).apply()
    }

    /** [action] that counts a use for [kind] when run. */
    fun counted(kind: String, action: QuickAction): QuickAction = action.copy(run = { hit(kind, action.label); action.run() })

    /**
     * The bubble's tools. With [adaptive] on, the three suggested tools for [kind] come first (marked in
     * [suggested]); the other [defaults] keep their order and every tool stays in the sheet and toolbar. [pinned]
     * (Delete, Select, More) stay last.
     */
    fun order(
        kind: String, defaults: List<QuickAction>, extras: List<QuickAction>, pinned: List<QuickAction>,
        starters: List<String>, adaptive: Boolean,
    ): Pair<List<QuickAction>, Set<String>> {
        val pool = (defaults + extras).distinctBy { it.label }.filter { a -> pinned.none { it.label == a.label } }
        val picks = if (adaptive) QuickSuggest.pick(
            pool.associate { it.label to (counts[key(kind, it.label)] ?: 0) }, starters, pool.map { it.label },
        ) else emptyList()
        val first = picks.mapNotNull { l -> pool.firstOrNull { it.label == l } }
        val rest = defaults.filter { it.label !in picks }
        return (first + rest + pinned).map { counted(kind, it) } to picks.toSet()
    }
}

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
internal fun QuickBubble(actions: List<QuickAction>, modifier: Modifier = Modifier, suggested: Set<String> = emptySet()) {
    // A small arrow folds the bubble down to itself; the toolbar below keeps the full list of tools.
    var collapsed by rememberSaveable { mutableStateOf(false) }
    val ink = MaterialTheme.colorScheme.onPrimary
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary)
            .then(if (collapsed) Modifier else Modifier.horizontalScroll(rememberScrollState()))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (collapsed) "▴" else "▾", color = ink, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { collapsed = !collapsed }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        if (!collapsed) for (a in actions) {
            Column(
                Modifier.width(62.dp).clip(RoundedCornerShape(10.dp))
                    .then(if (a.label in suggested) Modifier.background(ink.copy(alpha = 0.18f)) else Modifier)
                    .clickable(onClick = a.run).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ToolGlyph(a.glyph, a.label, 26.dp, ink)
                Text(
                    a.label, color = ink, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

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
            Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (count == 0) "Tap clips to select" else "$count selected",
                Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge,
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 12.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            for ((name, actions) in groups) {
                if (actions.isEmpty()) continue
                Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (a in actions) {
                        Column(
                            Modifier.width(80.dp).clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .clickable { onDismiss(); a.run() }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ToolGlyph(a.glyph, a.label, 30.dp)
                            Text(a.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}
