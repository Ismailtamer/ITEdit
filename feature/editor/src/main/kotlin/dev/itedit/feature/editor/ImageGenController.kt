package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.ImageGenAi
import dev.itedit.core.ai.ImageReply
import dev.itedit.core.ai.ImageResult
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.storage.FontLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AI image and sticker generation: one prompt through the user's own engines (Gemini free tier, OpenRouter free,
 * OpenAI-compatible or added ones). The picture lands in `files/stickers` and goes on the timeline as a sticker layer.
 */
internal class ImageGenController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: AiSettingsStore,
    private val add: (TitleStyle) -> Unit,
    private val toast: (String) -> Unit,
) {
    data class Picture(val bitmap: Bitmap, val via: String, val sticker: Boolean)

    sealed interface State {
        data object Idle : State
        data object Working : State
        data class Ready(val picture: Picture) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    /** [sticker]: ask for a one-subject sticker on white and cut the white away. [only]: just that engine. */
    fun generate(prompt: String, sticker: Boolean, only: AiProvider? = null) {
        if (job?.isActive == true || prompt.isBlank()) return
        _state.value = State.Working
        job = scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                runCatching {
                    val result = ImageGenAi.generate(
                        UrlConnectionTransport(), settings.imageConfigs(), ImageGenAi.prompt(prompt, sticker), settings.imageModels(), only,
                    )
                    when (result) {
                        is ImageResult.Failed -> State.Failed(result.message)
                        is ImageResult.Ok -> {
                            val bytes = when (val r = result.reply) {
                                is ImageReply.Bytes -> r.data
                                is ImageReply.Link -> FontLibrary.httpBytes(r.url)
                            }
                            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching State.Failed("${result.via} sent something that isn't a picture")
                            if (sticker) bmp = cutBackground(bmp)
                            State.Ready(Picture(bmp, result.via, sticker))
                        }
                    }
                }.getOrElse { State.Failed("Couldn't generate: ${it.message ?: it.javaClass.simpleName}") }
            }
        }
    }

    private fun cutBackground(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        return Bitmap.createBitmap(ImageGenAi.removeWhiteBackground(px, w, h), w, h, Bitmap.Config.ARGB_8888)
    }

    /** Saves the picture and adds it at the playhead as a sticker layer (a full-width layer when it isn't a sticker). */
    fun addToTimeline() {
        val pic = (_state.value as? State.Ready)?.picture ?: return
        scope.launch {
            val key = withContext(Dispatchers.IO) {
                val key = "ai/${System.currentTimeMillis()}.png"
                val dir = File(context.filesDir, "stickers").apply { mkdirs() }
                File(dir, ElementCatalog.fileName(key)).outputStream().use { pic.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                key
            }
            add(
                TitleStyle(
                    text = "", sticker = key, stickerTint = false, logoAspect = pic.bitmap.width.toFloat() / pic.bitmap.height,
                    sizeFraction = if (pic.sticker) 0.3f else 0.9f, shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.FADE,
                ),
            )
            toast("Added to the timeline")
            _state.value = State.Idle
        }
    }

    fun dismiss() { job?.cancel(); _state.value = State.Idle }
}
