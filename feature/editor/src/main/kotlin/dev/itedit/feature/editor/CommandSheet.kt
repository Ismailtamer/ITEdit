package dev.itedit.feature.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.CommandAi
import dev.itedit.core.ai.OfflineCommands
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.EditSteps
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.Silences
import dev.itedit.core.timeline.Timeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EXAMPLES = listOf(
    "Remove the pauses and the ums",
    "Make the captions yellow and bold",
    "Captions at the top, large",
    "احذف الفراغات والتردد",
    "اجعل الترجمة صفراء وكبيرة",
    "Add fade transitions and cut to the beat",
    "Cut the sentence about the price",
)

/**
 * Tell ITEdit what to do: type or say a request in Arabic or English; the user's free AI engine picks steps from
 * a fixed list (EditSteps). Every step is shown in plain words with a tick, and the pinned button runs the ticked
 * ones as one undo step. Nothing changes until then.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CommandSheet(
    vm: EditorViewModel,
    doc: ProjectDocument,
    settings: AiSettingsStore,
    silences: (Timeline) -> List<Silences.Cut>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<EditSteps.Plan?>(null) }
    var offline by remember { mutableStateOf(false) }
    var ticked by remember { mutableStateOf(emptySet<EditSteps.Step>()) }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text = it; plan = null; error = null }
        }
    }

    fun makePlan() {
        if (text.isBlank() || busy) return
        busy = true
        error = null
        plan = null
        offline = false
        scope.launch {
            val request = CommandAi.request(text, EditSteps.sentences(doc))
            val result = withContext(Dispatchers.IO) { AiRouter(UrlConnectionTransport()).complete(settings.configs(), request) }
            busy = false
            // No engine, no key or no internet: understand the request offline from keywords (Arabic and English).
            val local = if (result is AiResult.Ok) null else OfflineCommands.parse(text, EditSteps.sentences(doc)).takeIf { it.steps.isNotEmpty() }
            if (local != null) {
                offline = true
                plan = local
                ticked = local.steps.filter { EditSteps.blocker(doc, it) == null }.toSet()
                return@launch
            }
            when (result) {
                is AiResult.Failed -> error = result.message
                is AiResult.Clipboard -> error = "This needs an engine with a key (Gemini is free), or use simpler words like \"remove pauses\" or \"captions yellow\" to work offline."
                is AiResult.Ok -> {
                    val p = CommandAi.parse(result.text)
                    if (p == null) error = "The AI's answer wasn't understood. Try again or say it differently."
                    else {
                        plan = p
                        ticked = p.steps.filter { EditSteps.blocker(doc, it) == null }.toSet()
                    }
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tell ITEdit what to do", style = MaterialTheme.typography.titleLarge)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        text, { text = it; plan = null; error = null },
                        Modifier.weight(1f),
                        label = { Text("Type or say it, Arabic or English") },
                        minLines = 2,
                    )
                    OutlinedButton(onClick = {
                        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        try { speech.launch(i) } catch (_: ActivityNotFoundException) { error = "No speech recogniser on this phone. Type it instead." }
                    }) { Text("Say") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EXAMPLES.forEach { ex -> AssistChip(onClick = { text = ex; plan = null; error = null }, label = { Text(ex) }) }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                plan?.let { p ->
                    if (offline) Text("Understood offline from keywords (no internet or key needed). Check the steps below.", style = MaterialTheme.typography.bodySmall)
                    if (p.steps.isEmpty()) Text("Nothing in the editor's tool list matches that request.", style = MaterialTheme.typography.bodyMedium)
                    p.steps.forEach { step ->
                        val blocked = EditSteps.blocker(doc, step)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                step in ticked, { on -> ticked = if (on) ticked + step else ticked - step },
                                enabled = blocked == null,
                            )
                            Column {
                                Text(EditSteps.label(step), style = MaterialTheme.typography.bodyLarge)
                                Text(blocked ?: found(doc, step, silences), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (p.unsupported.isNotEmpty()) {
                        Text("Can't do yet: ${p.unsupported.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            val p = plan
            if (p == null) {
                Button(onClick = ::makePlan, enabled = text.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Thinking…" else "Show me the plan")
                }
            } else {
                val run = p.steps.filter { it in ticked }
                Button(
                    onClick = { vm.runSteps(run, silences); onDismiss() },
                    enabled = run.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (run.isEmpty()) "Nothing to apply" else "Apply ${run.size} step${if (run.size == 1) "" else "s"}") }
            }
        }
    }
}

/** What a step would find right now, in plain words. */
private fun found(doc: ProjectDocument, step: EditSteps.Step, silences: (Timeline) -> List<Silences.Cut>): String = when (step) {
    EditSteps.RemoveSilences -> silences(doc.timeline).let { c ->
        if (c.isEmpty()) "No long pauses found (sound may still be loading)" else "${c.size} pauses, ${"%.1f".format(c.sumOf { it.durationUs } / 1e6)} s"
    }
    is EditSteps.RemoveFillers -> Fillers.find(doc, step.tics).let { c -> if (c.isEmpty()) "None found" else "${c.size} found" }
    is EditSteps.Transitions -> "On every cut of the main track"
    EditSteps.SnapToBeats -> "Cuts within half a second of a beat mark move onto it"
    is EditSteps.CutSentences -> EditSteps.sentences(doc).let { all ->
        step.numbers.mapNotNull { all.getOrNull(it - 1) }.joinToString("\n") { "“" + it.take(60) + if (it.length > 60) "…”" else "”" }
    }
    is EditSteps.CaptionLook -> "Applies to all captions on the main caption track"
}
