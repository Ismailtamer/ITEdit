package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.ShortsAi
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.media.EdgeTam
import dev.itedit.core.project.Reframe
import dev.itedit.core.project.Shorts
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.Titles
import dev.itedit.core.project.TranscriptCuts
import dev.itedit.core.storage.ProjectStore
import dev.itedit.core.storage.RecentProject
import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.TrackKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * One-tap Shorts: finds complete moments of the captioned main track (AI through the user's own engines, or the
 * phone's own ranking when none works), lets the user adjust them, then makes each one its own 9:16 project (a copy
 * of this one, trimmed to the moment, with captions kept and a title). The open project is never changed.
 */
internal class ShortsController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: AiSettingsStore,
    private val store: ProjectStore,
    private val doc: () -> ProjectDocument?,
    private val playable: () -> ProjectDocument?,
    private val saveCurrent: suspend () -> Unit,
    private val rowOfCurrent: () -> RecentProject?,
    private val takenNames: () -> Set<String>,
    private val toast: (String) -> Unit,
) {
    data class Item(val moment: Shorts.Moment, val picked: Boolean = true)

    /** What the user found moments in: kept so adjusting and making use the same words even if the project moves on. */
    class Source(val doc: ProjectDocument, val words: List<TranscriptCuts.Word>, val sentences: List<TranscriptCuts.Sentence>)

    sealed interface State {
        data object Idle : State
        data class Working(val label: String, val percent: Int) : State
        data class Found(val items: List<Item>, val note: String) : State
        data class Made(val count: Int) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null
    private var source: Source? = null
    private var length = Shorts.Length(45_000_000L)
    private val router = AiRouter(UrlConnectionTransport())

    val running get() = job?.isActive == true

    /** True when the open project has words from auto captions to work with. */
    fun hasWords(d: ProjectDocument): Boolean = TranscriptCuts.words(d).size >= MIN_WORDS

    fun reset() {
        if (!running) _state.value = State.Idle
    }

    /** Shorts finished by the current [make] run, so a cancel can say how many exist already. */
    private var made = 0

    fun cancel() {
        job?.cancel()
        _state.value = if (made > 0) State.Made(made) else State.Idle
        made = 0
    }

    fun find(targetSeconds: Int, count: Int, useAi: Boolean) {
        if (running) return
        val d = doc() ?: return
        val words = TranscriptCuts.words(d)
        val sentences = TranscriptCuts.sentences(words)
        if (words.size < MIN_WORDS) {
            _state.value = State.Failed("Make auto captions first, then the moments can be found.")
            return
        }
        length = Shorts.Length(targetSeconds * 1_000_000L)
        source = Source(d, words, sentences)
        job = scope.launch {
            try {
                var note = ""
                var moments = emptyList<Shorts.Moment>()
                if (useAi) {
                    val ranges = mutableListOf<Triple<Int, Int, String>>()
                    val chunks = ShortsAi.chunks(words, sentences)
                    val per = maxOf(2, (count + chunks.size - 1) / chunks.size)
                    val configs = withContext(Dispatchers.IO) { settings.configs() }
                    var via = ""
                    for ((i, chunk) in chunks.withIndex()) {
                        _state.value = State.Working("Asking the AI, part ${i + 1} of ${chunks.size}", i * 100 / chunks.size)
                        val request = ShortsAi.request(words, sentences, chunk, per, targetSeconds)
                        val result = withContext(Dispatchers.IO) { router.complete(configs, request, order = AiRouter.BEST_FOR_ARABIC.takeIf { isArabic(words) }) }
                        when (result) {
                            is AiResult.Ok -> { via = result.provider.label; ranges += ShortsAi.parse(result.text, sentences.size) }
                            is AiResult.Clipboard -> { note = "No AI engine is on, so the phone picked the moments."; break }
                            is AiResult.Failed -> { note = "The AI did not answer (${result.message.lineSequence().first().take(80)}), so the phone picked the moments."; break }
                        }
                    }
                    moments = Shorts.fromRanges(words, sentences, ranges, length, count + 3)
                    if (moments.isNotEmpty()) note = "Picked by $via. Untick or adjust any moment."
                }
                if (moments.isEmpty()) {
                    moments = Shorts.fallback(words, sentences, length, count)
                    if (note.isEmpty()) note = "Picked by the phone: lively stretches that start and end on whole sentences."
                }
                _state.value = if (moments.isEmpty()) State.Failed("No moment of about $targetSeconds s found. Try a shorter length or add more speech.")
                else State.Found(moments.map { Item(it) }, note)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed("Could not find moments: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun isArabic(words: List<TranscriptCuts.Word>) = words.count { dev.itedit.core.project.ArabicText.hasArabic(it.text) } * 2 > words.size

    private fun edit(index: Int, change: (Item) -> Item?) {
        val f = _state.value as? State.Found ?: return
        val old = f.items.getOrNull(index) ?: return
        val new = change(old) ?: return
        _state.value = f.copy(items = f.items.toMutableList().also { it[index] = new })
    }

    fun toggle(index: Int) = edit(index) { it.copy(picked = !it.picked) }

    fun rename(index: Int, title: String) = edit(index) { it.copy(moment = it.moment.copy(title = title)) }

    /** Moves the start ([end] false) or the end by whole sentences, never past the other edge or the video. */
    fun nudge(index: Int, end: Boolean, sentences: Int) = edit(index) { item ->
        val s = source ?: return@edit null
        val m = item.moment
        val from = if (end) m.from else (m.from + sentences).coerceAtLeast(0)
        val to = if (end) (m.to + sentences).coerceAtMost(s.sentences.size) else m.to
        Shorts.moment(s.words, s.sentences, from, to, m.title)?.takeIf { it.durationUs <= Shorts.MAX_US }?.let { item.copy(moment = it) }
    }

    /** Where to play a moment from, on the open project's timeline. */
    fun startOf(index: Int): Long? = (_state.value as? State.Found)?.items?.getOrNull(index)?.moment?.startUs

    fun make(followSubject: Boolean, objectPrompt: dev.itedit.core.project.ObjectSelect.Prompt? = null) {
        if (running) return
        val found = _state.value as? State.Found ?: return
        val src = source ?: return
        val picked = found.items.filter { it.picked }.map { it.moment }
        if (picked.isEmpty()) return
        made = 0
        job = scope.launch {
            try {
                _state.value = State.Working("Saving this project", 0)
                saveCurrent()
                if (doc()?.timeline != src.doc.timeline) return@launch run { _state.value = State.Failed("The project changed since the moments were found. Find them again.") }
                val row = rowOfCurrent() ?: return@launch run { _state.value = State.Failed("Save this project first, then try again.") }
                val taken = takenNames().toMutableSet()
                val media = playable() ?: src.doc
                for ((i, m) in picked.withIndex()) {
                    val name = ProjectStore.uniqueName(m.title.ifBlank { "Short ${i + 1}" }.take(60)) { it in taken }
                    taken += name
                    _state.value = State.Working("Short ${i + 1} of ${picked.size}: $name", i * 100 / picked.size)
                    val (uri, copy) = store.duplicate(row, name, false)
                    val shaped = withContext(Dispatchers.Default) { shape(copy, src, m, name, followSubject, objectPrompt, media) { p -> _state.value = State.Working("Short ${i + 1} of ${picked.size}: following the subject", (i * 100 + p) / picked.size) } }
                    withContext(Dispatchers.IO) { store.save(uri, shaped) }
                    made++
                }
                _state.value = State.Made(picked.size)
                made = 0
                toast("Made ${picked.size} Shorts. Find them on the home screen")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed("Could not make the Shorts: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** The copy cut down to [m], in 9:16 with a title; every main clip fills the frame, following the subject if asked. */
    private suspend fun shape(
        copy: ProjectDocument, src: Source, m: Shorts.Moment, name: String, follow: Boolean, objectPrompt: dev.itedit.core.project.ObjectSelect.Prompt?, media: ProjectDocument, onProgress: (Int) -> Unit,
    ): ProjectDocument {
        val cuts = Shorts.cuts(src.words, src.sentences, m, copy.timeline.durationUs)
        var timeline = Fillers.apply(copy.timeline, cuts) { UUID.randomUUID().toString() }
        val out = AspectRatio.PORTRAIT_9_16.let { it.w.toFloat() / it.h }
        val main = timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO && !it.locked }
        val clips = main?.sortedClips.orEmpty()
        clips.forEachIndexed { i, c ->
            val ref = media.mediaById(c.mediaId)?.takeIf { it.kind == MediaKind.VIDEO || it.kind == MediaKind.IMAGE } ?: return@forEachIndexed
            val aspect = ReframeAnalyzer.displayAspect(ref) ?: return@forEachIndexed
            val horizontal = Reframe.pansX(c.props.crop.aspect(aspect), out)
            val samples = if (follow && ref.kind == MediaKind.VIDEO && ref.bundledPath == null) {
                suspend fun faces() = ReframeAnalyzer.analyze(context, Uri.parse(ref.originalUri), ref, c.sourceStartUs, c.sourceEndUs, horizontal) { p -> onProgress((i * 100 + p) / clips.size) }
                // A chosen object: the same spot at the clip's start names it. If it is not found there, faces are used for that clip.
                if (objectPrompt != null && EdgeTam.installed(context)) {
                    runCatching { ReframeAnalyzer.analyzeObject(context, Uri.parse(ref.originalUri), ref, c.sourceStartUs, c.sourceEndUs, c.sourceStartUs, objectPrompt, horizontal) { p -> onProgress((i * 100 + p) / clips.size) } }
                        .getOrElse { if (it is CancellationException) throw it else faces() }
                } else faces()
            } else {
                listOf(Reframe.Sample(c.sourceStartUs, null), Reframe.Sample(c.sourceEndUs, null))
            }
            Reframe.plan(c.props, aspect, out, samples)?.let { timeline = Edits.replaceProps(timeline, c.id, it) }
        }
        var next = copy.copy(timeline = timeline, outputAspect = AspectRatio.PORTRAIT_9_16.name, name = name)
        val style = TitleStyle(text = name, sizeFraction = 0.07f, outlineFraction = 0.06f)
        next = Titles.add(next, 0, style, { UUID.randomUUID().toString() }, durationUs = minOf(3_000_000L, timeline.durationUs), props = ClipProps(y = Animated(-0.55f))).first
        return next
    }

    private companion object {
        const val MIN_WORDS = 20
    }
}
