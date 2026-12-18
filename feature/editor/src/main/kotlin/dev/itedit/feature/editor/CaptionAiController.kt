package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AiProvider
import dev.itedit.core.ai.AiRequest
import dev.itedit.core.ai.AiResult
import dev.itedit.core.ai.AiRouter
import dev.itedit.core.ai.CaptionAi
import dev.itedit.core.ai.CloudThrottle
import dev.itedit.core.ai.Instructions
import dev.itedit.core.ai.Languages
import dev.itedit.core.ai.ProviderConfig
import dev.itedit.core.ai.RoughCutAi
import dev.itedit.core.ai.TitleAi
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.BilingualMode
import dev.itedit.core.project.CaptionPresets
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.RoughCut
import dev.itedit.core.subtitle.SubtitleCue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Caption cleanup and translation through the BYOK router (P3-02). The AI only proposes text; the user reviews a
 * diff and picks which lines to apply, in one undo step. Timings never change (SubtitleValidator).
 */
internal class CaptionAiController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val doc: () -> ProjectDocument?,
    private val edit: ((ProjectDocument, () -> String) -> ProjectDocument) -> Unit,
    private val toast: (String) -> Unit,
    /** The timeline multi-select: when it holds captions or clips, only those captions are worked on. */
    private val selection: () -> Set<String> = { emptySet() },
) {
    val settings = AiSettingsStore(context)
    private val router = AiRouter(UrlConnectionTransport())

    /** True while the timeline multi-select has items: translation and cleanup work on just those. */
    val hasSelection: Boolean get() = selection().isNotEmpty()

    /** Captions being worked on: their track, clip ids and cues, same order. */
    data class Source(val trackId: String, val clipIds: List<String>, val cues: List<SubtitleCue>)

    private class RateLimitedException(val result: AiResult.Failed) : RuntimeException(result.message)

    private data class OneTapOutcome(
        val language: String,
        val cues: List<SubtitleCue>? = null,
        val via: String = "",
        val error: String? = null,
    )

    /** Runs [router.complete] through [throttle] so HTTP 429 / free-limit replies back off and retry. */
    private suspend fun completeWithThrottle(
        throttle: CloudThrottle,
        configs: List<ProviderConfig>,
        req: AiRequest,
        only: AiProvider? = null,
        order: List<AiProvider>? = null,
    ): AiResult = try {
        throttle.run {
            val result = withContext(Dispatchers.IO) { router.complete(configs, req, only, order) }
            if (result is AiResult.Failed && CloudThrottle.isHttp429(IllegalStateException(result.message))) {
                throw RateLimitedException(result)
            }
            result
        }
    } catch (e: RateLimitedException) {
        e.result
    }

    sealed interface State {
        data object Idle : State
        data class Working(val done: Int, val total: Int) : State
        data class Paste(val source: Source, val prompt: String, val newTrack: Boolean) : State
        /** [newTrack]: the result goes on a new caption track above the original instead of replacing its text. */
        data class Review(val source: Source, val parsed: CaptionAi.Parsed, val via: String, val newTrack: Boolean) : State
        /** Title ideas (P3-03): the user adds the ones they like as title layers. */
        data class TitleIdeas(val ideas: List<String>, val via: String) : State
        data class TitlePaste(val prompt: String) : State
        /** Script to rough cut (P3-03): AI picks by beat index, merged into the plan by the script sheet. */
        data class ScriptPaste(val prompt: String) : State
        data class ScriptPicks(val picks: Map<Int, RoughCut.Take>, val via: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    private fun source(ids: Set<String> = selection()): Source? {
        val d = doc() ?: return null
        val (track, picked) = Captions.pick(d, ids) ?: return null
        val clips = picked.filter { Captions.text(d, it).isNotBlank() }
        if (clips.isEmpty()) return null
        return Source(track.id, clips.map { it.id }, clips.map { SubtitleCue(it.startUs, it.endUs, Captions.text(d, it), Captions.speaker(d, it)) })
    }

    /**
     * Cleans up or translates the shown captions. [newTrack] keeps the original track and puts the result on a new one;
     * [only] uses just that provider instead of the whole chain; [order] reorders the chain (e.g. best for Arabic).
     * [from] is the main source language, "" to detect each line.
     */
    fun run(
        task: CaptionAi.Task, language: String, newTrack: Boolean = false, only: AiProvider? = null,
        from: String = "", order: List<AiProvider>? = null, ids: Set<String>? = null,
    ) {
        if (job?.isActive == true) return
        val src = source(ids ?: selection()) ?: return toast(if (selection().isEmpty()) "Add captions first" else "The selection has no captions; make auto captions for it first")
        job = scope.launch {
            try {
                // Added translation engines (P3-01f) go first for translation.
                val configs = withContext(Dispatchers.IO) {
                    if (task == CaptionAi.Task.TRANSLATE) settings.translationConfigs() + settings.configs() else settings.configs()
                }
                val notes = Instructions.forTextAi(withContext(Dispatchers.IO) { settings.activeInstructions() })
                val chunks = src.cues.chunked(CaptionAi.CHUNK)
                val edited = ArrayList<SubtitleCue>(src.cues.size)
                var via = ""
                // Up to 3 requests at once (preserving PR #148 parallel chunks) with adaptive HTTP 429 retry/backoff.
                val throttle = CloudThrottle(maxConcurrent = 3)
                val finished = AtomicInteger()
                _state.value = State.Working(0, chunks.size)
                val results = coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            completeWithThrottle(throttle, configs, CaptionAi.request(task, chunk, language, from, notes), only, order)
                                .also { _state.value = State.Working(finished.incrementAndGet(), chunks.size) }
                        }
                    }.awaitAll()
                }
                for ((chunk, result) in chunks.zip(results)) {
                    when (result) {
                        is AiResult.Clipboard -> {
                            // One prompt with every caption, so a single paste covers it.
                            val all = CaptionAi.request(task, src.cues, language, from, notes)
                            _state.value = State.Paste(src, "${all.system}\n\n${all.prompt}", newTrack)
                            return@launch
                        }
                        is AiResult.Failed -> return@launch fail(result.message)
                        is AiResult.Ok -> {
                            val parsed = CaptionAi.parse(chunk, result.text)
                            if (!parsed.ok) return@launch fail("${result.via} replied in the wrong shape; nothing changed. Try again.")
                            edited += parsed.edited
                            via = result.via
                        }
                    }
                }
                review(src, CaptionAi.compare(src.cues, edited), via, newTrack)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "AI request failed")
            }
        }
    }

    /** Translates the captions with Google's on-device models (no key), then shows the same review. */
    fun translateOnDevice(language: String, newTrack: Boolean, ids: Set<String>? = null) {
        if (job?.isActive == true) return
        val src = source(ids ?: selection()) ?: return toast(if (selection().isEmpty()) "Add captions first" else "The selection has no captions; make auto captions for it first")
        job = scope.launch {
            try {
                val out = GoogleTranslate.translate(src.cues.map { it.text }, language) { i -> _state.value = State.Working(i, src.cues.size) }
                val edited = src.cues.mapIndexed { i, c -> c.copy(text = out[i]) }
                review(src, CaptionAi.compare(src.cues, edited), "Google on this phone", newTrack)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Google translation failed")
            }
        }
    }

    /**
     * One-tap wizard translation: translates into every language in [languages] concurrently (bounded by
     * [CloudThrottle] with 3 permits), falling back automatically to on-device [GoogleTranslate] when no cloud/local
     * chat provider is configured. Every language must pass [CaptionAi.compare] (`SubtitleValidator.validateTextOnlyEdit`)
     * before all valid new tracks, [bilingualMode] and optional [stylePresetId] commit in one atomic undoable edit.
     */
    fun translateBatchOneTap(
        languages: List<String>,
        bilingualMode: BilingualMode,
        stylePresetId: String?,
        ids: Set<String>? = null,
    ): Boolean {
        val targets = languages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (targets.isEmpty()) return false
        if (job?.isActive == true) {
            toast("AI is already working; wait a moment and try again")
            return false
        }
        val targetIds = ids ?: selection()
        val src = source(targetIds) ?: run {
            toast(
                if (targetIds.isEmpty()) "Add captions first"
                else "The selection has no captions; make auto captions for it first",
            )
            return false
        }
        job = scope.launch {
            try {
                val configs = withContext(Dispatchers.IO) { settings.translationConfigs() + settings.configs() }
                val cloudConfigs = configs.filter {
                    it.provider != AiProvider.CLIPBOARD && it.provider.chat && it.enabled &&
                        (!it.provider.needsKey || it.apiKey.isNotBlank())
                }
                val useCloud = cloudConfigs.isNotEmpty()
                val notes = if (useCloud) {
                    Instructions.forTextAi(withContext(Dispatchers.IO) { settings.activeInstructions() })
                } else ""
                val throttle = CloudThrottle(maxConcurrent = 3)
                val chunks = src.cues.chunked(CaptionAi.CHUNK)
                val totalSteps = if (useCloud) targets.size * chunks.size else targets.size
                val finished = AtomicInteger()
                _state.value = State.Working(0, totalSteps)

                val outcomes = coroutineScope {
                    targets.map { lang ->
                        async(Dispatchers.IO) {
                            if (useCloud) {
                                try {
                                    val order = if (Languages.isArabic(lang)) AiRouter.BEST_FOR_ARABIC else null
                                    val chunkResults = coroutineScope {
                                        chunks.map { chunk ->
                                            async(Dispatchers.IO) {
                                                completeWithThrottle(
                                                    throttle,
                                                    cloudConfigs,
                                                    CaptionAi.request(CaptionAi.Task.TRANSLATE, chunk, lang, from = "", instructions = notes),
                                                    order = order,
                                                ).also {
                                                    _state.value = State.Working(finished.incrementAndGet(), totalSteps)
                                                }
                                            }
                                        }.awaitAll()
                                    }
                                    val edited = ArrayList<SubtitleCue>(src.cues.size)
                                    var via = ""
                                    var err: String? = null
                                    for ((chunk, result) in chunks.zip(chunkResults)) {
                                        when (result) {
                                            is AiResult.Ok -> {
                                                val parsedChunk = CaptionAi.parse(chunk, result.text)
                                                if (!parsedChunk.ok) {
                                                    err = "${result.via} replied in the wrong shape"
                                                    break
                                                }
                                                edited += parsedChunk.edited
                                                via = result.via
                                            }
                                            is AiResult.Failed -> {
                                                err = result.message
                                                break
                                            }
                                            is AiResult.Clipboard -> {
                                                err = "No cloud AI configured"
                                                break
                                            }
                                        }
                                    }
                                    if (err != null) {
                                        OneTapOutcome(lang, error = err)
                                    } else {
                                        val validated = CaptionAi.compare(src.cues, edited)
                                        if (!validated.ok) OneTapOutcome(lang, error = "validation failed")
                                        else OneTapOutcome(lang, cues = validated.edited, via = via)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    OneTapOutcome(lang, error = e.message ?: "translation failed")
                                }
                            } else {
                                try {
                                    val out = throttle.run {
                                        GoogleTranslate.translate(src.cues.map { it.text }, lang) { _ -> }
                                    }
                                    _state.value = State.Working(finished.incrementAndGet(), totalSteps)
                                    if (out.size != src.cues.size) {
                                        OneTapOutcome(lang, error = "line count mismatch")
                                    } else {
                                        val edited = src.cues.mapIndexed { i, c -> c.copy(text = out[i]) }
                                        val validated = CaptionAi.compare(src.cues, edited)
                                        if (!validated.ok) OneTapOutcome(lang, error = "validation failed")
                                        else OneTapOutcome(lang, cues = validated.edited, via = "Google on this phone")
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    _state.value = State.Working(finished.incrementAndGet(), totalSteps)
                                    OneTapOutcome(lang, error = e.message ?: "Google translation failed")
                                }
                            }
                        }
                    }.awaitAll()
                }

                _state.value = State.Idle
                if (source(src.clipIds.toSet()) != src) {
                    toast("Captions changed while translating; run it again")
                    return@launch
                }

                val succeeded = outcomes.filter { it.cues != null }
                val failed = outcomes.filter { it.cues == null }
                if (succeeded.isEmpty()) {
                    val reason = failed.firstOrNull()?.error ?: "Translation failed"
                    toast("Couldn't translate captions: $reason")
                    return@launch
                }

                val preset = stylePresetId?.let { id -> CaptionPresets.ALL.firstOrNull { it.id == id } }
                edit { d, newId ->
                    val trackClips = d.timeline.track(src.trackId).sortedClips
                        .filter { Captions.isCaption(it) && Captions.text(d, it).isNotBlank() }
                    var updated = if (preset != null) {
                        Captions.setStyle(d, src.trackId, CaptionPresets.apply(Captions.style(d, src.trackId), preset))
                    } else d
                    val newTracks = succeeded.map { outcome ->
                        val translated = outcome.cues!!
                        val byClipId = src.clipIds.indices.associate { i -> src.clipIds[i] to translated[i].text }
                        val cues = trackClips.map { c ->
                            SubtitleCue(c.startUs, c.endUs, byClipId[c.id] ?: Captions.text(d, c), Captions.speaker(d, c))
                        }
                        ("s-" + newId().take(8)) to cues
                    }
                    updated = Captions.addTranslatedTracks(updated, src.trackId, newTracks, newId)
                        .copy(bilingualMode = bilingualMode)
                    if (preset != null) {
                        Captions.visibleTracks(updated).forEach { track ->
                            val currentStyle = Captions.style(updated, track.id)
                            if (currentStyle.presetId != preset.id) {
                                updated = Captions.setStyle(updated, track.id, CaptionPresets.apply(currentStyle, preset))
                            }
                        }
                    }
                    updated
                }

                val addedNames = succeeded.joinToString { it.language }
                val via = succeeded.first().via
                val summary = "Added $addedNames captions ($via). Tap a caption to edit lines, or Undo."
                if (failed.isEmpty()) {
                    toast(summary)
                } else {
                    val skipped = failed.joinToString { "${it.language} (${it.error ?: "failed"})" }
                    toast("$summary Skipped: $skipped")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Translation failed")
            }
        }
        return true
    }

    /** Asks for title ideas from the captions; a new run replaces the old list. */
    fun suggestTitles() {
        if (job?.isActive == true) return
        val src = source() ?: return toast("Make captions first, then ask for titles")
        val request = TitleAi.request(src.cues)
        job = scope.launch {
            try {
                _state.value = State.Working(0, 1)
                val configs = withContext(Dispatchers.IO) { settings.configs() }
                when (val result = withContext(Dispatchers.IO) { router.complete(configs, request) }) {
                    is AiResult.Clipboard -> _state.value = State.TitlePaste("${request.system}\n\n${request.prompt}")
                    is AiResult.Failed -> fail(result.message)
                    is AiResult.Ok -> titleIdeas(result.text, result.provider.label)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Couldn't suggest titles")
            }
        }
    }

    private fun titleIdeas(reply: String, via: String) {
        val ideas = TitleAi.parse(reply)
        if (ideas.isEmpty()) fail("No titles in that reply. Try again.") else _state.value = State.TitleIdeas(ideas, via)
    }

    private var scriptJob: Pair<List<String>, List<RoughCut.Phrase>>? = null

    /** Asks the AI which transcript phrases say each script beat (for lines said in other words). */
    fun matchScript(beats: List<String>) {
        if (job?.isActive == true) return
        val d = doc() ?: return
        val phrases = RoughCut.phrases(d)
        if (phrases.isEmpty() || beats.isEmpty()) return toast("Make auto captions for your clips first")
        val names = d.media.associate { it.id to it.displayName }
        val request = RoughCutAi.request(beats, phrases, names)
        scriptJob = beats to phrases
        job = scope.launch {
            try {
                _state.value = State.Working(0, 1)
                val configs = withContext(Dispatchers.IO) { settings.configs() }
                when (val result = withContext(Dispatchers.IO) { router.complete(configs, request) }) {
                    is AiResult.Clipboard -> _state.value = State.ScriptPaste("${request.system}\n\n${request.prompt}")
                    is AiResult.Failed -> fail(result.message)
                    is AiResult.Ok -> scriptPicks(result.text, result.provider.label)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Couldn't match script")
            }
        }
    }

    private fun scriptPicks(reply: String, via: String) {
        val (beats, phrases) = scriptJob ?: return fail("Run the script match again")
        val d = doc() ?: return fail("No project open")
        val picks = RoughCutAi.parse(reply, beats.size, phrases.size).mapNotNull { (beat, range) ->
            RoughCut.takeFromPhrases(d, phrases, range.first, range.last, beats[beat])?.let { beat to it }
        }.toMap()
        if (picks.isEmpty()) fail("The AI found no matching lines. Check the clips have captions.") else _state.value = State.ScriptPicks(picks, via)
    }

    /** The user pasted the Claude app's reply. */
    fun paste(reply: String) {
        if (_state.value is State.TitlePaste) return titleIdeas(reply, AiProvider.CLIPBOARD.label)
        if (_state.value is State.ScriptPaste) return scriptPicks(reply, AiProvider.CLIPBOARD.label)
        val s = _state.value as? State.Paste ?: return
        val parsed = CaptionAi.parse(s.source.cues, reply)
        if (!parsed.ok) return toast("That reply doesn't match the ${s.source.cues.size} captions. Copy the whole reply and try again.")
        review(s.source, parsed, AiProvider.CLIPBOARD.label, s.newTrack)
    }

    private fun review(src: Source, parsed: CaptionAi.Parsed, via: String, newTrack: Boolean) {
        if (!parsed.ok) {
            fail("$via replied in the wrong shape; nothing changed. Try again.")
            return
        }
        if (parsed.changes.isEmpty()) {
            _state.value = State.Idle
            val next = queue.removeFirstOrNull()
            if (next != null) {
                // Allow the queued job to start immediately before the current coroutine unwinds.
                job = null
                next.invoke(src.clipIds.toSet())
            } else {
                toast("No changes suggested")
            }
        } else {
            _state.value = State.Review(src, parsed, via, newTrack)
        }
    }

    /** Applies the chosen changes as one undo step, if the captions haven't changed since the request. */
    /**
     * More languages to translate after this one, each on its own new track from the same original captions.
     * Each starts when the previous review is applied (so every AI text is still shown as a diff first).
     */
    private val queue = ArrayDeque<(Set<String>) -> Unit>()

    fun queueMore(runs: List<(Set<String>) -> Unit>) { queue.clear(); queue.addAll(runs) }

    fun apply(indices: Set<Int>) {
        val s = _state.value as? State.Review
        applyNow(indices)
        if (s != null) queue.removeFirstOrNull()?.invoke(s.source.clipIds.toSet())
    }

    private fun applyNow(indices: Set<Int>) {
        val s = _state.value as? State.Review ?: return
        _state.value = State.Idle
        if (source(s.source.clipIds.toSet()) != s.source) return toast("Captions changed while the AI was working; run it again")
        val picked = s.parsed.changes.filter { it.index in indices }
        if (picked.isEmpty()) return
        if (s.newTrack) {
            // Unticked and unselected lines keep their original text, so the new track (the one shown) still
            // covers every caption on the original track.
            val now = doc() ?: return
            val after = picked.associate { s.source.clipIds[it.index] to it.after }
            val cues = now.timeline.track(s.source.trackId).sortedClips
                .filter { Captions.isCaption(it) && Captions.text(now, it).isNotBlank() }
                .map { c -> SubtitleCue(c.startUs, c.endUs, after[c.id] ?: Captions.text(now, c), Captions.speaker(now, c)) }
            edit { d, newId -> Captions.addTrackAbove(d, s.source.trackId, "s-" + newId().take(8), cues, newId) }
            return toast("Added a caption track with ${picked.size} translated lines; the original track is kept below it")
        }
        edit { d, newId -> picked.fold(d) { acc, c -> Captions.setText(acc, s.source.clipIds[c.index], c.after, newId) } }
        toast("Updated ${picked.size} captions")
    }

    fun dismiss() {
        queue.clear()
        job?.cancel()
        _state.value = State.Idle
    }

    /** Sends a one-line test through the router and reports which provider answered. */
    fun test() {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    router.complete(settings.configs().filter { it.provider != AiProvider.CLIPBOARD }, AiRequest("Reply with the single word OK.", "Test"))
                }
                toast(
                    when (r) {
                        is AiResult.Ok -> "${r.via} works"
                        is AiResult.Failed -> r.message
                        is AiResult.Clipboard -> ""
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "AI test failed")
            }
        }
    }

    suspend fun save(config: ProviderConfig, newKey: String?) = settings.save(config, newKey)

    /**
     * Tests one engine with what the user typed, before or after saving. [newKey] blank uses the saved key.
     * Returns true and "Gemini works" or false and the reason.
     */
    suspend fun testOne(config: ProviderConfig, newKey: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val key = newKey.trim().ifEmpty { settings.configs().firstOrNull { it.provider == config.provider }?.apiKey.orEmpty() }
        when (val r = router.complete(listOf(config.copy(enabled = true, apiKey = key)), AiRequest("Reply with the single word OK.", "Test"))) {
            is AiResult.Ok -> true to "${r.via} works"
            is AiResult.Failed -> false to r.message
            is AiResult.Clipboard -> true to "Ready: it copies a prompt for the Claude app"
        }
    }

    // ---- Engines from a GitHub link (P3-01f) --------------------------------------------------------------

    sealed interface EngineSearch {
        data object Idle : EngineSearch
        data object Busy : EngineSearch
        data class Found(val engines: List<AddedEngine>) : EngineSearch
        data class Failed(val message: String) : EngineSearch
    }

    private val _engineSearch = MutableStateFlow<EngineSearch>(EngineSearch.Idle)
    val engineSearch: StateFlow<EngineSearch> = _engineSearch.asStateFlow()

    /** Looks up the engines a pasted GitHub link offers; nothing is installed until the user adds one. */
    fun findEngines(link: String) {
        _engineSearch.value = EngineSearch.Busy
        scope.launch {
            _engineSearch.value = try {
                EngineSearch.Found(EngineFinder.find(link))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EngineSearch.Failed(e.message ?: "Couldn't read that link (${e.javaClass.simpleName})")
            }
        }
    }

    fun addEngine(engine: AddedEngine) {
        scope.launch {
            // Updating keeps the on/off choice; a changed model file is downloaded again on next use.
            val old = settings.engines.first().firstOrNull { it.engine.id == engine.id }?.engine
            if (old != null && old.files != engine.files) withContext(Dispatchers.IO) { EngineFinder.deleteFiles(context, old) }
            settings.saveEngine(engine.copy(enabled = old?.enabled ?: true))
            val left = (_engineSearch.value as? EngineSearch.Found)?.engines.orEmpty().filter { it.id != engine.id }
            _engineSearch.value = if (left.isEmpty()) EngineSearch.Idle else EngineSearch.Found(left)
            toast("Added ${engine.name}")
        }
    }

    suspend fun saveEngine(engine: AddedEngine, newKey: String?) = settings.saveEngine(engine, newKey)

    /** Forgets the engine and its key, and deletes any model it downloaded. */
    fun removeEngine(engine: AddedEngine) {
        scope.launch {
            settings.removeEngine(engine.id)
            withContext(Dispatchers.IO) { EngineFinder.deleteFiles(context, engine) }
            toast("Removed ${engine.name}")
        }
    }

    private fun fail(message: String) {
        val skipped = queue.size
        queue.clear()
        _state.value = State.Idle
        val suffix = when (skipped) {
            0 -> ""
            1 -> " (1 queued language skipped)"
            else -> " ($skipped queued languages skipped)"
        }
        toast(message + suffix)
    }
}
