package dev.itedit.feature.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.TranscriptCuts

/**
 * Edit by text: the main track's spoken words as a script. Tap a word to jump the playhead there; long-press to
 * pick it (then tap more words to add or remove them, or pick a whole sentence). The pinned button cuts every
 * picked word and closes the gap in one undo step; captions follow because the cut is a ripple on all tracks.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun TranscriptSheet(vm: EditorViewModel, doc: ProjectDocument, onMakeCaptions: () -> Unit, onDismiss: () -> Unit) {
    val words = remember(doc.timeline, doc.words) { TranscriptCuts.words(doc) }
    var picked by remember(words) { mutableStateOf(emptySet<Int>()) }
    var last by remember(words) { mutableStateOf<Int?>(null) }
    val cuts = remember(words, picked) { TranscriptCuts.cuts(words, picked) }
    val rtl = remember(words) { words.count { ArabicText.hasArabic(it.text) } * 2 > words.size }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Edit by text", style = MaterialTheme.typography.titleLarge)
            if (words.isEmpty()) {
                Text("No words yet. Make auto captions first and the script appears here.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { onDismiss(); onMakeCaptions() }, modifier = Modifier.fillMaxWidth()) { Text("Make auto captions") }
            } else {
                Text(
                    "Tap a word to jump there. Long-press to pick words to cut; tap more to add or remove them.",
                    style = MaterialTheme.typography.bodySmall,
                )
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            words.forEach { w ->
                                val on = w.index in picked
                                Text(
                                    w.text,
                                    style = MaterialTheme.typography.bodyLarge,
                                    textDecoration = if (on) TextDecoration.LineThrough else null,
                                    color = if (on) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .background(
                                            if (on) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                last = w.index
                                                if (picked.isEmpty()) vm.seekTo(w.startUs) else picked = if (on) picked - w.index else picked + w.index
                                            },
                                            onLongClick = { last = w.index; picked = if (on) picked - w.index else picked + w.index },
                                        )
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { last?.let { i -> TranscriptCuts.sentenceOf(words, i)?.let { s -> picked = picked + (s.from until s.to) } } },
                        enabled = last != null,
                    ) { Text("Pick sentence") }
                    OutlinedButton(onClick = { picked = emptySet() }, enabled = picked.isNotEmpty()) { Text("Clear") }
                }
                val saved = cuts.sumOf { it.durationUs } / 1e6
                Button(
                    onClick = { vm.cutFillers(cuts); picked = emptySet() },
                    enabled = cuts.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (cuts.isEmpty()) "Pick words to cut" else "Cut ${picked.size} words (${"%.1f".format(saved)} s shorter)") }
            }
        }
    }
}
