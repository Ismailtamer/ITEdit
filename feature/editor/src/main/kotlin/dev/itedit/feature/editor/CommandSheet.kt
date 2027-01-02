package dev.itedit.feature.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.ClipboardBridge
import dev.itedit.core.ai.CommandAi
import dev.itedit.core.ai.OfflineCommands
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.media.LocalLlm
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
    val context = LocalContext.current
    var askedClaude by rememberSaveable { mutableStateOf(false) }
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

    fun show(reply: String) {
        val p = CommandAi.parse(reply)
        if (p == null) error = "The answer wasn't understood. Copy Claude's whole reply and tap Paste again."
        else {
            plan = p
            ticked = p.steps.filter { EditSteps.blocker(doc, it) == null }.toSet()
        }
    }

    /** Works with no key at all: copy the question, ask in the Claude app, paste the JSON answer back. */
    fun askClaude() {
        if (text.isBlank()) return
        val q = ClipboardBridge.prompt(CommandAi.request(text, EditSteps.sentences(doc)))
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("ITEdit question", q))
        askedClaude = true
        error = null
        context.packageManager.getLaunchIntentForPackage("com.anthropic.claude")?.let { runCatching { context.startActivity(it) } }
    }

    fun pasteClaude() {
        val pasted = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (pasted.isBlank()) error = "Nothing to paste yet: copy Claude's answer first." else show(pasted)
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
            // No engine, no key or no internet: the on-phone model if downloaded, then keywords (Arabic and English).
            val onPhone = if (result !is AiResult.Failed) null else withContext(Dispatchers.IO) {
                LocalLlm.installed(context)?.let { m ->
                    runCatching { CommandAi.parse(LocalLlm.ask(context, m, request.system, request.prompt)) }.getOrNull()
                }
            }?.takeIf { it.steps.isNotEmpty() }
            busy = false
            val local = if (result !is AiResult.Failed) null else onPhone ?: OfflineCommands.parse(text, EditSteps.sentences(doc)).takeIf { it.steps.isNotEmpty() }
            if (local != null) {
                offline = true
                plan = local
                ticked = local.steps.filter { EditSteps.blocker(doc, it) == null }.toSet()
                return@launch
            }
            when (result) {
                is AiResult.Failed -> error = result.message
                is AiResult.Clipboard -> askClaude()
                is AiResult.Ok -> show(result.text)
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
                        text, { text = it; plan = null; error = null; askedClaude = false },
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
                    EXAMPLES.forEach { ex -> AssistChip(onClick = { text = ex; plan = null; error = null; askedClaude = false }, label = { Text(ex) }) }
                }
                if (askedClaude && plan == null) {
                    Text("Question copied. Ask it in the Claude app, copy the whole answer, then come back and tap Paste.", style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (plan == null) LocalLlmSection(vm.localLlm)
                plan?.let { p ->
                    if (offline) Text("Understood offline (no internet or key needed). Check the steps below.", style = MaterialTheme.typography.bodySmall)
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
                if (askedClaude) {
                    Button(onClick = ::pasteClaude, modifier = Modifier.fillMaxWidth()) { Text("Paste Claude's answer") }
                    OutlinedButton(onClick = { askedClaude = false }, modifier = Modifier.fillMaxWidth()) { Text("Back") }
                } else {
                    Button(onClick = ::makePlan, enabled = text.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Thinking…" else "Show me the plan")
                    }
                    OutlinedButton(onClick = ::askClaude, enabled = text.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Ask in the Claude app instead (no key needed)")
                    }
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
