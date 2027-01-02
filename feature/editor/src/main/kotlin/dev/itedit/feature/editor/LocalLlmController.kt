package dev.itedit.feature.editor

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.LocalLlm
import dev.itedit.core.whisper.WhisperModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The optional on-phone language model (LiteRT-LM): which one is installed and the download. */
internal class LocalLlmController(private val context: Context, private val scope: CoroutineScope, private val toast: (String) -> Unit) {

    /** Download percent of the model being fetched, or null. */
    val downloading = MutableStateFlow<Int?>(null)
    private val _installed = MutableStateFlow(LocalLlm.installed(context))
    val installed: StateFlow<LocalLlm.Model?> = _installed.asStateFlow()

    private var job: Job? = null

    fun download(model: LocalLlm.Model) {
        if (job?.isActive == true) return
        job = scope.launch {
            downloading.value = 0
            val file = LocalLlm.modelFile(context, model)
            try {
                WhisperModels.downloadTo(model.url, file, model.minBytes) { downloading.value = it }
                _installed.value = LocalLlm.installed(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Model download failed")
            } finally {
                downloading.value = null
            }
        }
    }

    fun remove() {
        LocalLlm.MODELS.forEach { LocalLlm.modelFile(context, it).delete() }
        _installed.value = null
    }
}

/** Download or remove the on-phone model that understands commands with no internet. */
@Composable
internal fun LocalLlmSection(c: LocalLlmController) {
    val installed by c.installed.collectAsState()
    val percent by c.downloading.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            percent != null -> ProgressLine("Downloading on-phone AI", percent?.takeIf { it >= 0 })
            installed != null -> {
                Text("On-phone AI is on (${installed?.label}). With no internet or key it understands your request on the phone.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = c::remove) { Text("Remove on-phone AI") }
            }
            else -> {
                Text(
                    "Optional: download an on-phone AI once so requests are understood with no internet or key (free, Qwen3, runs only on this phone).",
                    style = MaterialTheme.typography.bodySmall,
                )
                LocalLlm.MODELS.forEach { m -> Button(onClick = { c.download(m) }, modifier = Modifier) { Text("Download: ${m.label}") } }
            }
        }
    }
}
