package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.itedit.core.media.DepthEstimator
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.media.ParallaxLayers
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Parallax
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

/**
 * Photo motion helpers for the editor (P3-07): the depth model download, building depth layers for a photo
 * (one at a time) and the small pictures the animated preset tiles draw.
 */
internal class PhotoMotionController(private val context: Context, private val scope: CoroutineScope, private val toast: (String) -> Unit) {

    sealed interface ModelState {
        data object Missing : ModelState
        data class Downloading(val percent: Int) : ModelState
        data object Ready : ModelState
    }

    private val _model = MutableStateFlow<ModelState>(if (DepthEstimator.installed(context)) ModelState.Ready else ModelState.Missing)
    val model: StateFlow<ModelState> = _model.asStateFlow()

    /** What is being worked on ("Finding depth…"), or null. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    /** Bumped when new layers exist, so tiles reload them. */
    private val _layersVersion = MutableStateFlow(0)
    val layersVersion: StateFlow<Int> = _layersVersion.asStateFlow()

    private var download: Job? = null
    private var job: Job? = null
    private val tiles = LruCache<String, List<ImageBitmap>>(6)

    fun downloadModel() {
        if (download?.isActive == true) return
        download = scope.launch {
            _model.value = ModelState.Downloading(0)
            try {
                WhisperModels.downloadTo(DepthEstimator.URL, DepthEstimator.modelFile(context)) { _model.value = ModelState.Downloading(it) }
                _model.value = ModelState.Ready
            } catch (e: CancellationException) {
                _model.value = ModelState.Missing
                throw e
            } catch (e: Exception) {
                _model.value = ModelState.Missing
                toast(e.message ?: "Depth model download failed")
            }
        }
    }

    fun ready(media: MediaRef, p: Parallax) = ParallaxLayers.ready(context, media.id, p)

    /** Builds the layers [p] needs for [media] (if missing), then calls [done] on the main thread. */
    fun prepare(media: MediaRef, p: Parallax, done: () -> Unit) {
        if (ready(media, p)) return done()
        if (_model.value != ModelState.Ready) return toast("Download the depth model first")
        if (job?.isActive == true) return toast("Still working on the last photo")
        job = scope.launch {
            _busy.value = "Finding depth and separating layers…"
            try {
                withContext(Dispatchers.Default) {
                    ParallaxLayers.build(context, media, Uri.parse(media.bundledPath ?: media.originalUri), p) { DepthEstimator.open(context) }
                }
                _layersVersion.value++
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Parallax failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _busy.value = null
            }
        }
    }

    /**
     * Pictures for the animated tiles: the depth layers (back to front) when [p] has them, else the photo alone.
     * Small (about 240 px) and cached.
     */
    suspend fun tileLayers(media: MediaRef, p: Parallax?): List<ImageBitmap> = withContext(Dispatchers.IO) {
        val layered = p != null && ParallaxLayers.ready(context, media.id, p)
        val key = if (layered) "${media.id}|${p!!.layers}|${p.flipDepth}|${_layersVersion.value}" else media.id
        tiles.get(key)?.let { return@withContext it }
        val pics = if (layered) {
            ParallaxLayers.load(context, media.id, p!!, TILE)?.bitmaps
        } else {
            FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), 0, TILE)?.let(::listOf)
        } ?: return@withContext emptyList()
        pics.map { it.asImageBitmap() }.also { tiles.put(key, it) }
    }

    private companion object {
        const val TILE = 240
    }
}
