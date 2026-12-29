package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.quran.Quran
import dev.itedit.core.project.quran.QuranCaptions
import dev.itedit.core.project.quran.QuranMatcher
import dev.itedit.core.project.quran.VerseRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quran verse captions (Q-01). The words come only from the bundled Tanzil text; the audio is used to time them and,
 * when asked, to suggest which verse it is. A weak match is shown as weak and the surah and verses can always be typed.
 * [startUs]..[endUs] is the part of the project the recitation is in (the selected clip, else everything).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuranSheet(vm: EditorViewModel, doc: ProjectDocument, startUs: Long, endUs: Long, onDismiss: () -> Unit) {
    val quran by produceState<Quran?>(null) { value = withContext(Dispatchers.Default) { Quran.instance } }
    var surah by rememberSaveable { mutableStateOf("1") }
    var from by rememberSaveable { mutableStateOf("1") }
    var to by rememberSaveable { mutableStateOf("1") }
    var maxWords by rememberSaveable { mutableStateOf(6) }
    var candidates by remember { mutableStateOf<List<QuranMatcher.Candidate>?>(null) }
    var listening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val heard = remember(doc.words, startUs, endUs) { QuranCaptions.heardText(doc, startUs, endUs) }
    val q = quran
    val range = remember(surah, from, to, q) {
        val s = surah.toIntOrNull() ?: return@remember null
        val a = from.toIntOrNull() ?: return@remember null
        val b = (to.toIntOrNull() ?: a).coerceAtLeast(a)
        if (a < 1) return@remember null
        VerseRange(s, a, b).takeIf { q?.isValid(it) == true }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quran verse captions", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "The verse text always comes from the verified Tanzil text and is never written by AI. Speech is only used to find which verse it is and to time the words. Verse captions are locked: no tool can change their words.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Find from speech", style = MaterialTheme.typography.titleSmall)
                if (heard.isBlank()) {
                    Text("Make auto captions first (Arabic) so ITEdit knows what was said, or choose the verses below.", style = MaterialTheme.typography.bodySmall)
                } else {
                    OutlinedButton(
                        enabled = !listening && q != null,
                        onClick = {
                            listening = true
                            scope.launch {
                                candidates = withContext(Dispatchers.Default) { QuranMatcher(Quran.instance).find(heard) }
                                listening = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (listening) "Looking..." else "Find the verse in this audio") }
                }
                val found = candidates
                if (found != null && found.isEmpty()) Text("Couldn't tell which verse this is. Choose it below.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                found?.forEach { c ->
                    val sure = when { c.score >= 0.75 -> "Likely"; c.score >= 0.5 -> "Possible"; else -> "Weak match" }
                    OutlinedButton(
                        onClick = { surah = c.range.surah.toString(); from = c.range.from.toString(); to = c.range.to.toString() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("$sure: ${q?.surah(c.range.surah)?.name ?: ""} ${c.range}  (${(c.score * 100).toInt()}%)") }
                }
                Text("Choose by hand", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
                    OutlinedTextField(surah, { surah = it.filter(Char::isDigit).take(3) }, label = { Text("Surah 1-114") }, keyboardOptions = numbers, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(from, { from = it.filter(Char::isDigit).take(3) }, label = { Text("From verse") }, keyboardOptions = numbers, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(to, { to = it.filter(Char::isDigit).take(3) }, label = { Text("To verse") }, keyboardOptions = numbers, singleLine = true, modifier = Modifier.weight(1f))
                }
                val s = surah.toIntOrNull()?.takeIf { it in 1..114 }?.let { q?.surah(it) }
                if (s != null) Text("${s.nameAr}  ·  ${s.name} (${s.meaning}), ${s.verses} verses", style = MaterialTheme.typography.bodyMedium)
                if (q != null && range == null) Text("No such verse. Check the numbers.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                range?.let { Text(q!!.script(it, maxWords).lines().take(3).joinToString("\n"), style = MaterialTheme.typography.bodyLarge) }
                Text("Words per line", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(4, 6, 8, 10).forEach { n -> FilterChip(selected = maxWords == n, onClick = { maxWords = n }, label = { Text("$n") }) }
                }
                Text(
                    if (heard.isBlank()) "No speech to follow: the words are spread evenly over the clip, so adjust the timing."
                    else "Words are timed to the recitation and added on their own track above your captions, which stay as they are.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(Quran.CREDIT, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                onClick = { range?.let { vm.addQuranCaptions(it, startUs, endUs, maxWords); onDismiss() } },
                enabled = range != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(range?.let { "Add verses $it as captions" } ?: "Add verse captions") }
        }
    }
}
