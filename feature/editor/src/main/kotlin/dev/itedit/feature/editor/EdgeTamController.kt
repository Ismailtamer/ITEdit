package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.media.EdgeTam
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

/** The optional EdgeTAM model (tap to cut out, erase and follow any object): download state and the download itself. */
internal class EdgeTamController(private val context: Context, private val scope: CoroutineScope, private val toast: (String) -> Unit) {

    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Ready : State
    }

    private val _state = MutableStateFlow<State>(if (EdgeTam.installed(context)) State.Ready else State.Missing)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    fun download() {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = State.Downloading(0)
            val file = EdgeTam.modelFile(context)
            try {
                WhisperModels.downloadTo(EdgeTam.URL, file, EdgeTam.MIN_BYTES) { _state.value = State.Downloading(it) }
                if (!withContext(Dispatchers.IO) { EdgeTam.verified(file) }) {
                    file.delete()
                    error("The downloaded model is damaged. Try again.")
                }
                _state.value = State.Ready
            } catch (e: CancellationException) {
                _state.value = State.Missing
                throw e
            } catch (e: Exception) {
                _state.value = State.Missing
                toast(e.message ?: "Model download failed")
            }
        }
    }
}
