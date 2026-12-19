package dev.itedit.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.itedit.core.ai.RoughCutAi
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.RoughCut

/**
 * Script to rough cut (P3-03): paste a script, match each sentence to the spoken words of the imported clips
 * (on this phone, optionally helped by the AI), review a take per line, then build the main track in one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScriptSheet(vm: EditorViewModel, doc: ProjectDocument, onDismiss: () -> Unit) {
    val ai = vm.captionAi
    val aiState by ai.state.collectAsStateWithLifecycle()
    var script by rememberSaveable { mutableStateOf("") }
    var plan by remember { mutableStateOf<List<RoughCut.Beat>?>(null) }
    var replace by rememberSaveable { mutableStateOf(true) }
    // Beat index to chosen take index; a beat missing here is left out.
    val chosen = remember(plan) { mutableStateMapOf<Int, Int>().apply { plan?.forEach { if (it.takes.isNotEmpty()) put(it.index, 0) } } }
    val names = remember(doc.media) { doc.media.associate { it.id to it.displayName } }

    LaunchedEffect(aiState) {
        val s = aiState as? CaptionAiController.State.ScriptPicks ?: return@LaunchedEffect
        plan?.let { p ->
            val merged = RoughCutAi.merge(p, s.picks)
            val keep = chosen.toMap()
            plan = merged
            // Keep the user's picks; lines the AI newly matched start ticked.
            chosen.clear()
            merged.forEach { b -> (keep[b.index] ?: if (b.takes.isNotEmpty() && p[b.index].takes.isEmpty()) 0 else null)?.let { chosen[b.index] = it } }
        }
        ai.dismiss()
    }

    StudioSheetFrame(title = "Script to rough cut", onDismiss = onDismiss, scrollable = true) {
            val p = plan
            if (RoughCut.sources(doc).isEmpty()) {
                Text("Import your clips and make auto captions first (Captions, Auto captions). Matching uses the words they hear.")
            } else if (p == null) {
                Text("Paste or write your script. Each sentence is matched to the take that says it; you check every line before anything changes.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    script,
                    { script = it },
                    label = { Text("Script") },
                    textStyle = bidiTextStyle(MaterialTheme.typography.bodyMedium),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp),
                )
                Button(onClick = { plan = RoughCut.plan(doc, script) }, enabled = script.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Match on this phone")
                }
            } else {
                val found = p.count { it.takes.isNotEmpty() }
                Text("$found of ${p.size} lines found. Untick a line to leave it out; tap the take to try another.", style = MaterialTheme.typography.bodySmall)
                val working = aiState as? CaptionAiController.State.Working
                if (working != null) {
                    ProgressLine("Asking AI to match lines", working.total.takeIf { it > 1 }?.let { percentOf(working.done, it) })
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { plan = null }) { Text("Edit script") }
                        OutlinedButton(onClick = { ai.matchScript(p.map { it.text }) }) { Text("Ask AI to match more") }
                    }
                }
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(p, key = { it.index }) { beat -> BeatRow(beat, chosen[beat.index], names) { if (it == null) chosen.remove(beat.index) else chosen[beat.index] = it } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = replace, onClick = { replace = true }, label = { Text("Replace main track") })
                    FilterChip(selected = !replace, onClick = { replace = false }, label = { Text("Add at the end") })
                }
                val takes = p.mapNotNull { b -> chosen[b.index]?.let { b.takes.getOrNull(it) } }
                Button(
                    onClick = { vm.buildRoughCut(takes, replace); onDismiss() },
                    enabled = takes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Build rough cut: ${takes.size} clips, ${"%.1f".format(takes.sumOf { it.durationUs } / 1e6)} s") }
                if (replace) Text("Other tracks stay as they are. Undo brings the old cut back.", style = MaterialTheme.typography.bodySmall)
            }
    }
}

@Composable
private fun BeatRow(beat: RoughCut.Beat, pick: Int?, names: Map<String, String>, onPick: (Int?) -> Unit) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
        Checkbox(pick != null, { on -> onPick(if (on) 0 else null) }, enabled = beat.takes.isNotEmpty())
        Column(Modifier.weight(1f)) {
            Text("${beat.index + 1}. \u2068${beat.text}\u2069", style = bidiTextStyle(MaterialTheme.typography.bodyMedium))
            val take = beat.takes.getOrNull(pick ?: 0)
            if (take == null) {
                Text("Not found in your clips", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    "\"\u2068${take.spoken}\u2069\"",
                    style = bidiTextStyle(MaterialTheme.typography.bodySmall),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val label = "${names[take.mediaId] ?: "Clip"} at ${formatTime(take.sourceStartUs)}, " +
                    "${"%.1f".format(take.durationUs / 1e6)} s" + (if (take.byAi) ", AI pick" else "") +
                    (if (beat.takes.size > 1) "  (take ${(pick ?: 0) + 1} of ${beat.takes.size})" else "")
                if (beat.takes.size > 1 && pick != null) {
                    TextButton(onClick = { onPick((pick + 1) % beat.takes.size) }) { Text(label, style = MaterialTheme.typography.labelSmall) }
                } else {
                    Text(label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
