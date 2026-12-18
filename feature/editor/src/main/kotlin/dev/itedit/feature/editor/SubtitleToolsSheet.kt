package dev.itedit.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.Captions
import dev.itedit.core.project.NumberInput
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.subtitle.CueTools
import dev.itedit.core.timeline.TrackKind

private val FPS_CHOICES = listOf(23.976, 24.0, 25.0, 29.97, 30.0)

/**
 * Subtitle tools (N-32) for one caption track: offset, two-point resync, FPS conversion, find and replace
 * (ignoring case and Arabic tashkeel/accents), line wrapping by characters per line, and a QA scan with jump-to.
 * Every action is one undo step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitleToolsSheet(vm: EditorViewModel, doc: ProjectDocument, playheadUs: Long, onDismiss: () -> Unit) {
    val tracks = doc.timeline.tracks.filter { t -> t.kind == TrackKind.SUBTITLE && t.clips.any(Captions::isCaption) }
    var trackId by rememberSaveable { mutableStateOf(tracks.firstOrNull()?.id) }
    val track = tracks.firstOrNull { it.id == trackId } ?: tracks.firstOrNull() ?: return
    val cues = remember(doc, track.id) { Captions.rawCues(doc, track.id) }
    fun apply(done: String, f: (List<dev.itedit.core.subtitle.SubtitleCue>) -> List<dev.itedit.core.subtitle.SubtitleCue>) = vm.editCues(track.id, done, f)
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Subtitle tools", style = MaterialTheme.typography.titleLarge)
            if (tracks.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tracks.forEachIndexed { i, t -> FilterChip(selected = t.id == track.id, onClick = { trackId = t.id }, label = { Text("Track ${i + 1}") }) }
                }
            }

            Text("Timing", style = MaterialTheme.typography.titleSmall)
            var offset by remember { mutableStateOf("") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(offset, { offset = it }, Modifier.width(160.dp), label = { Text("Shift (ms, + or −)") }, singleLine = true, keyboardOptions = decimal)
                OutlinedButton(enabled = NumberInput.parse(offset) != null, onClick = {
                    val ms = NumberInput.parse(offset) ?: return@OutlinedButton
                    apply("Shifted ${ms.toLong()} ms") { CueTools.shift(it, (ms * 1000).toLong()) }
                }) { Text("Shift all") }
            }
            var first by remember(cues) { mutableStateOf(secs(cues.firstOrNull()?.startUs ?: 0)) }
            var last by remember(cues) { mutableStateOf(secs(cues.lastOrNull()?.startUs ?: 0)) }
            Text("Two-point resync: where the first and last captions should start (seconds).", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(first, { first = it }, Modifier.width(120.dp), label = { Text("First") }, singleLine = true, keyboardOptions = decimal)
                OutlinedButton(onClick = { first = secs(playheadUs) }) { Text("Playhead") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(last, { last = it }, Modifier.width(120.dp), label = { Text("Last") }, singleLine = true, keyboardOptions = decimal)
                OutlinedButton(onClick = { last = secs(playheadUs) }) { Text("Playhead") }
            }
            val a = NumberInput.parse(first)
            val b = NumberInput.parse(last)
            OutlinedButton(enabled = a != null && b != null && cues.size >= 2, onClick = {
                apply("Resynced") { CueTools.resync(it, (a!! * 1e6).toLong(), (b!! * 1e6).toLong()) }
            }) { Text("Resync") }
            var fromFps by remember { mutableStateOf(23.976) }
            var toFps by remember { mutableStateOf(25.0) }
            Text("Frame rate: from", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FPS_CHOICES.forEach { f -> FilterChip(selected = fromFps == f, onClick = { fromFps = f }, label = { Text("$f") }) }
            }
            Text("to", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FPS_CHOICES.forEach { f -> FilterChip(selected = toFps == f, onClick = { toFps = f }, label = { Text("$f") }) }
            }
            OutlinedButton(enabled = fromFps != toFps, onClick = { apply("Converted $fromFps → $toFps fps") { CueTools.convertFps(it, fromFps, toFps) } }) { Text("Convert") }

            Text("Find and replace", style = MaterialTheme.typography.titleSmall)
            var find by rememberSaveable { mutableStateOf("") }
            var repl by rememberSaveable { mutableStateOf("") }
            var matchCase by rememberSaveable { mutableStateOf(false) }
            var matchMarks by rememberSaveable { mutableStateOf(false) }
            OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), label = { Text("Find") }, singleLine = true)
            OutlinedTextField(repl, { repl = it }, Modifier.fillMaxWidth(), label = { Text("Replace with") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = matchCase, onClick = { matchCase = !matchCase }, label = { Text("Match case") })
                FilterChip(selected = matchMarks, onClick = { matchMarks = !matchMarks }, label = { Text("Match diacritics") })
            }
            val count = remember(cues, find, matchCase, matchMarks) { cues.sumOf { CueTools.matches(it.text, find, !matchCase, !matchMarks).size } }
            OutlinedButton(enabled = count > 0, onClick = {
                apply("Replaced $count") { CueTools.replaceAll(it, find, repl, !matchCase, !matchMarks).first }
            }) { Text(if (find.isEmpty()) "Replace all" else "Replace all ($count found)") }

            CaptionLayoutSection(cues) { done, f -> apply(done, f) }

            Text("Line wrap", style = MaterialTheme.typography.titleSmall)
            var cpl by rememberSaveable { mutableStateOf("42") }
            var maxLines by rememberSaveable { mutableStateOf(2) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(cpl, { cpl = it }, Modifier.width(140.dp), label = { Text("Chars per line") }, singleLine = true, keyboardOptions = decimal)
                FilterChip(selected = maxLines == 1, onClick = { maxLines = 1 }, label = { Text("1 line") })
                FilterChip(selected = maxLines == 2, onClick = { maxLines = 2 }, label = { Text("2 lines") })
            }
            OutlinedButton(enabled = (NumberInput.parse(cpl)?.toInt() ?: 0) >= 8, onClick = {
                val n = NumberInput.parse(cpl)!!.toInt()
                apply("Re-wrapped") { list -> list.map { it.copy(text = CueTools.wrap(it.text, n, maxLines)) } }
            }) { Text("Re-wrap all") }

            Text("QA check", style = MaterialTheme.typography.titleSmall)
            val issues = remember(cues) { CueTools.qa(cues) }
            if (issues.isEmpty()) Text("No problems found.", style = MaterialTheme.typography.bodySmall)
            issues.take(50).forEach { issue ->
                val c = cues[issue.index]
                Text(
                    "${formatTime(c.startUs)}  ${issue.kind.label}: ${issue.detail}  · ${c.text.replace('\n', ' ').take(30)}",
                    Modifier.fillMaxWidth().clickable { vm.seekTo(c.startUs) }.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (issues.size > 50) Text("…and ${issues.size - 50} more", style = MaterialTheme.typography.bodySmall)
            if (issues.any { it.kind == CueTools.IssueKind.GAP }) {
                OutlinedButton(onClick = { apply("Closed tiny gaps") { CueTools.closeGaps(it) } }) { Text("Close tiny gaps") }
            }
        }
    }
}

private fun secs(us: Long) = "%.3f".format(java.util.Locale.ROOT, us / 1e6)
