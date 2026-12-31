package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.media.Modnet
import dev.itedit.core.whisper.WhisperModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The optional MODNet model (soft-edged people cutout): download state and the download itself. */
internal class ModnetController(private val context: Context, private val scope: CoroutineScope, private val toast: (String) -> Unit) {

    private val _state = MutableStateFlow<EdgeTamController.State>(if (Modnet.installed(context)) EdgeTamController.State.Ready else EdgeTamController.State.Missing)
    val state: StateFlow<EdgeTamController.State> = _state.asStateFlow()

    private var job: Job? = null

    fun download() {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = EdgeTamController.State.Downloading(0)
            val file = Modnet.modelFile(context)
            try {
                WhisperModels.downloadTo(Modnet.URL, file, Modnet.MIN_BYTES) { _state.value = EdgeTamController.State.Downloading(it) }
                if (!withContext(Dispatchers.IO) { Modnet.verified(file) }) {
                    file.delete()
                    error("The downloaded model is damaged. Try again.")
                }
                _state.value = EdgeTamController.State.Ready
            } catch (e: CancellationException) {
                _state.value = EdgeTamController.State.Missing
                throw e
            } catch (e: Exception) {
                _state.value = EdgeTamController.State.Missing
                toast(e.message ?: "Model download failed")
            }
        }
    }
}
