package dev.itedit.feature.editor

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.subtitle.CueLayout
import dev.itedit.core.subtitle.SubtitleCue

/** Saved "lines per caption" layouts, kept in plain preferences as `name|wordsPerLine|lines`. */
private class LayoutTemplates(context: Context) {
    private val prefs = context.getSharedPreferences("caption_layouts", Context.MODE_PRIVATE)
    fun all(): List<Triple<String, Int, Int>> = prefs.getStringSet("t", emptySet()).orEmpty().mapNotNull { s ->
        val p = s.split('|')
        if (p.size == 3) Triple(p[0], p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null) else null
    }.sortedBy { it.first }
    fun save(words: Int, lines: Int) {
        val name = "${if (words <= 0) "Auto" else "$words words"} × $lines line${if (lines > 1) "s" else ""}"
        prefs.edit().putStringSet("t", prefs.getStringSet("t", emptySet()).orEmpty() + "$name|$words|$lines").apply()
    }
    fun delete(name: String) {
        prefs.edit().putStringSet("t", prefs.getStringSet("t", emptySet()).orEmpty().filterNot { it.startsWith("$name|") }.toSet()).apply()
    }
}

/** "Lines per caption" (words per line, 1-3 lines, Auto, saved templates) and "Match to a script" for one track. */
@Composable
internal fun CaptionLayoutSection(cues: List<SubtitleCue>, apply: (String, (List<SubtitleCue>) -> List<SubtitleCue>) -> Unit) {
    val context = LocalContext.current
    val templates = remember { LayoutTemplates(context) }
    var saved by remember { mutableStateOf(templates.all()) }
    var words by rememberSaveable { mutableStateOf(0) }
    var lines by rememberSaveable { mutableStateOf(2) }
    Text("Lines per caption", style = MaterialTheme.typography.titleSmall)
    Text("Words per line", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 2, 3, 4, 5, 6, 8).forEach { n -> FilterChip(selected = words == n, onClick = { words = n }, label = { Text(if (n == 0) "Auto" else "$n") }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..3).forEach { n -> FilterChip(selected = lines == n, onClick = { lines = n }, label = { Text("$n line${if (n > 1) "s" else ""}") }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = cues.isNotEmpty(), onClick = { apply("Laid out captions") { CueLayout.reflow(it, words, lines) } }) { Text("Apply") }
        OutlinedButton(onClick = { templates.save(words, lines); saved = templates.all() }) { Text("Save as template") }
    }
    if (saved.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            saved.forEach { (name, w, l) ->
                FilterChip(selected = w == words && l == lines, onClick = { words = w; lines = l }, label = { Text(name) })
            }
        }
        OutlinedButton(onClick = { saved.firstOrNull { it.second == words && it.third == lines }?.let { templates.delete(it.first); saved = templates.all() } }) { Text("Delete selected template") }
    }

    Text("Match to a script", style = MaterialTheme.typography.titleSmall)
    Text(
        "Paste the speech as written. Captions take its exact words and punctuation and keep the timing of the audio. Run auto captions first.",
        style = MaterialTheme.typography.bodySmall,
    )
    var script by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(script, { script = it }, Modifier.fillMaxWidth(), label = { Text("Script") }, minLines = 3, maxLines = 8)
    OutlinedButton(enabled = script.isNotBlank() && cues.isNotEmpty(), onClick = { apply("Matched script") { CueLayout.alignScript(it, script) } }) { Text("Match captions to script") }
}
