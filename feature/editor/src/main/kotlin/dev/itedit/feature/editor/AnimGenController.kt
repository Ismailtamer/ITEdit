package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.LottieAi
import dev.itedit.core.ai.TitleMotionAi
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.media.StickerFrames
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.TitleStyle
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
 * "Describe an animation": the user's own AI engines fill in a small spec of shapes and motions ([LottieAi]), which
 * is turned into a Lottie sticker in `files/stickers` (key `ai/<ts>.json`), previewed looping, then added as a sticker
 * layer. Preview and export draw it with the same [StickerFrames], so they match.
 */
internal class AnimGenController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: AiSettingsStore,
    private val add: (TitleStyle) -> Unit,
    private val addTitleTemplate: (ElementCatalog.Template) -> Unit,
    private val toast: (String) -> Unit,
) {
    data class Made(val key: String, val name: String, val via: String)

    sealed interface State {
        data object Idle : State
        data object Working : State
        /** The Claude-app path: copy [prompt], paste the reply back. */
        data class Paste(val prompt: String) : State
        data class Ready(val made: Made) : State
        /** A normal editable title built from ITEdit's own looks and effects. */
        data class ReadyTitle(val template: ElementCatalog.Template, val via: String) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null
    private val dir = File(context.filesDir, "stickers").apply { mkdirs() }

    /** Draws the saved animation, for the preview. */
    val frames = StickerFrames(dir)

    private val router = AiRouter(UrlConnectionTransport())
    private var lastDescription = ""
    private var lastTitle = false

    /** [title]: a styled, animated text title instead of a shape sticker. */
    fun generate(description: String, title: Boolean = false, only: AiProvider? = null) {
        if (job?.isActive == true || description.isBlank()) return
        lastDescription = description
        lastTitle = title
        _state.value = State.Working
        job = scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                runCatching {
                    when (val r = router.complete(settings.configs(), if (title) TitleMotionAi.request(description) else LottieAi.request(description), only)) {
                        is AiResult.Clipboard -> State.Paste(r.prompt)
                        is AiResult.Failed -> State.Failed(r.message)
                        is AiResult.Ok -> fromReply(r.text, r.via)
                    }
                }.getOrElse { State.Failed("Couldn't make it: ${it.message ?: it.javaClass.simpleName}") }
            }
        }
    }

    /** The reply pasted back from the Claude app. */
    fun usePasted(reply: String) {
        scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                runCatching { fromReply(reply, "Claude app") }.getOrElse { State.Failed("Couldn't save it: ${it.message ?: it.javaClass.simpleName}") }
            }
        }
    }

    private fun fromReply(reply: String, via: String): State {
        if (lastTitle) return TitleMotionAi.parse(reply)?.let { State.ReadyTitle(it, via) } ?: State.Failed("$via didn't send a usable title. Try again or reword it.")
        val (spec, lottie) = LottieAi.make(reply) ?: return State.Failed("$via didn't send a usable animation. Try again or reword it.")
        val key = "ai/${System.currentTimeMillis()}.json"
        File(dir, ElementCatalog.fileName(key)).writeText(lottie)
        return State.Ready(Made(key, spec.name, via))
    }

    fun addToTimeline() {
        val made = (_state.value as? State.Ready)?.made ?: return
        add(
            TitleStyle(
                text = "", sticker = made.key, stickerTint = false, logoAspect = 1f, sizeFraction = 0.35f, shadow = false,
                animIn = TitleAnim.NONE, animOut = TitleAnim.FADE,
            ),
        )
        toast("Added to the timeline")
        _state.value = State.Idle
    }

    fun addTitleToTimeline() {
        val t = (_state.value as? State.ReadyTitle)?.template ?: return
        addTitleTemplate(t)
        _state.value = State.Idle
    }

    fun again() { if (lastDescription.isNotBlank()) { discard(); generate(lastDescription, lastTitle) } }

    private fun discard() {
        (_state.value as? State.Ready)?.let { File(dir, ElementCatalog.fileName(it.made.key)).delete() }
    }

    fun dismiss() { job?.cancel(); discard(); _state.value = State.Idle }
}
