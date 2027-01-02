package dev.itedit.feature.editor

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.SpeechEngine
import dev.itedit.core.media.CoverPainter
import dev.itedit.core.media.CutoutMattes
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.media.LutLibrary
import dev.itedit.core.media.MediaImporter
import dev.itedit.core.media.PreviewController
import dev.itedit.core.media.SelfieSegmenter
import dev.itedit.core.media.SpectrumStore
import dev.itedit.core.project.Dubbing
import dev.itedit.core.project.ElementCatalog
import dev.itedit.core.project.VideoCover
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.BrandKit
import dev.itedit.core.project.BrandFrame
import dev.itedit.core.project.BrandLogo
import dev.itedit.core.project.Branding
import dev.itedit.core.project.CaptionWords
import kotlin.math.roundToInt
import dev.itedit.core.project.Waveform
import dev.itedit.core.project.Beats
import dev.itedit.core.project.Captions
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.project.ClipPreset
import dev.itedit.core.project.ClipProcess
import dev.itedit.core.project.UpscaleTarget
import dev.itedit.core.project.Upscaling
import dev.itedit.core.project.ClipProcessing
import dev.itedit.core.project.Erasing
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.project.FrameShape
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.History
import dev.itedit.core.project.HistoryCodec
import dev.itedit.core.project.ImportPlanner
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.PresetPart
import dev.itedit.core.project.PopularLooks
import dev.itedit.core.project.PopularTemplates
import dev.itedit.core.project.Presets
import dev.itedit.core.project.ProjectArchive
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.quran.QuranCaptions
import dev.itedit.core.project.quran.VerseRange
import dev.itedit.core.project.Reframe
import dev.itedit.core.project.Relink
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.project.RoughCut
import dev.itedit.core.project.Silences
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.TitleAnim
import dev.itedit.core.project.TemplateCatalog
import dev.itedit.core.project.UpdateItem
import dev.itedit.core.project.UpdatesFeed
import dev.itedit.core.project.Titles
import dev.itedit.core.project.Particles
import dev.itedit.core.project.VizStyle
import dev.itedit.core.project.Transcripts
import dev.itedit.core.project.font.GoogleFamily
import dev.itedit.core.project.font.OpenFont
import dev.itedit.core.project.font.WebFont
import dev.itedit.core.storage.FontAddResult
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.storage.MediaLocator
import dev.itedit.core.storage.ProjectDatabase
import dev.itedit.core.storage.ProjectStore
import dev.itedit.core.storage.RecentProject
import dev.itedit.core.subtitle.SubtitleFormats
import dev.itedit.core.timeline.Batch
import dev.itedit.core.timeline.Canvas
import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.Bezier
import dev.itedit.core.timeline.Links
import dev.itedit.core.timeline.ChromaKey
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.Crop
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.EditMode
import dev.itedit.core.timeline.AnimPhase
import dev.itedit.core.timeline.ClipAnim
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.SpotKind
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.Erase
import dev.itedit.core.timeline.EraseArea
import dev.itedit.core.timeline.Fit
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.Prop
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.LaneExport
import dev.itedit.core.timeline.TrackKind
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.animated
import dev.itedit.core.whisper.WhisperModels
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import dev.itedit.core.project.LibraryItem
import dev.itedit.core.project.LibrarySort
import dev.itedit.core.project.ProjectLibrary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.flow.map

data class EditorUiState(
    val history: History<ProjectDocument>? = null,
    val bundleUri: Uri? = null,
    val selectedClipId: String? = null,
    /** Multi-select mode: null when off; otherwise the picked clips and captions (may be empty). */
    val multiSelect: Set<String>? = null,
    val playheadUs: Long = 0,
    /** Timeline zoom: pixels per second. */
    val pxPerSecond: Float = 120f,
    val isPlaying: Boolean = false,
    val busy: Boolean = false,
    /** What the busy step is doing, and its percent (-1 when it can't be measured). */
    val busyLabel: String? = null,
    val busyPercent: Int = -1,
    val message: String? = null,
    /** Last-used export settings for this session. */
    val exportSettings: ExportSettings = ExportSettings(aspect = AspectRatio.ORIGINAL),
    /** Font chosen in the font picker (document URI); subtitle styling (P1-08) uses it. */
    val fontKey: String? = null,
    val fontsRefreshing: Boolean = false,
    /** "Saved …" / "Could not add …" banner shown at the top of the font library. */
    val fontNotice: FontNotice? = null,
    /** Google Fonts families being downloaded, plus [IMPORTING] while phone files are copied in. */
    val fontsBusy: Set<String> = emptySet(),
    val catalogLoading: Boolean = false,
    val catalogError: String? = null,
    /** Where each media item is readable right now (bundle copy or original), from [MediaLocator]. */
    val mediaUris: Map<String, String> = emptyMap(),
    val missingMedia: List<MediaRef> = emptyList(),
    val showRelink: Boolean = false,
) {
    val document: ProjectDocument? get() = history?.present

    /** The document as preview, export and the timeline see it: resolved URIs, missing media left out. */
    val playable: ProjectDocument?
        get() = document?.let { doc -> Relink.playable(doc, mediaUris, missingMedia.mapTo(HashSet()) { it.id }) }
}

/**
 * Single source of UI state for home + editor. Every edit goes through [Edits] and is recorded in [History];
 * live drags use [History.replace] and commit one undo step at the end.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val store = ProjectStore(app, ProjectDatabase.get(app))
    private val importer = MediaImporter(app)
    val preview = PreviewController(app).also { it.onProblem = { text -> toast(text) } }
    val fonts = FontLibrary(app)

    /** BYOK AI caption tools (P3-02). */
    internal val captionAi by lazy { CaptionAiController(app, viewModelScope, ::currentDoc, ::editCaptions, ::toast) {
        // A single selected video or audio clip scopes captions and translation to it (several clips: pick one).
        _state.value.multiSelect.orEmpty().ifEmpty { singleMediaSelection() }
    } }
    internal val shorts by lazy {
        ShortsController(
            app, viewModelScope, captionAi.settings, store,
            doc = ::currentDoc, playable = { _state.value.playable },
            saveCurrent = { save() }, rowOfCurrent = { currentDoc()?.let { rowOf(it.id) } },
            takenNames = { recents.value.mapTo(HashSet()) { it.name } }, toast = ::toast,
        )
    }
    internal val animGen by lazy { AnimGenController(app, viewModelScope, captionAi.settings, { addTitle(it) }, ::addTemplate, ::toast) }
    internal val imageGen by lazy { ImageGenController(app, viewModelScope, captionAi.settings, { addTitle(it) }, ::toast) }
    private val locator = MediaLocator(app)

    private fun singleMediaSelection(): Set<String> {
        val id = _state.value.selectedClipId ?: return emptySet()
        val clip = currentDoc()?.timeline?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id } ?: return emptySet()
        val kind = currentDoc()?.mediaById(clip.mediaId)?.kind
        return if (kind == MediaKind.VIDEO || kind == MediaKind.AUDIO) setOf(id) else emptySet()
    }

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    /**
     * [state] with the playhead zeroed: the screen collects this so a playing video (the playhead moves ~60 times a
     * second) doesn't rebuild the whole editor. Whatever follows the playhead reads [playhead] instead.
     */
    val screenState: StateFlow<EditorUiState> = _state
        .map { if (it.playheadUs == 0L) it else it.copy(playheadUs = 0L) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, _state.value)
    val playhead: StateFlow<Long> = _state.map { it.playheadUs }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    val recents: StateFlow<List<RecentProject>> =
        store.recents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var saveJob: Job? = null
    private var journalSeq = System.currentTimeMillis()
    private val journalLock = Mutex()
    private var journalFailureShown = false
    private var positionJob: Job? = null
    private var locateJob: Job? = null

    init {
        // Trash keeps projects for 30 days, then removes them for good.
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            for (row in store.recents.first().filter { r -> r.trashedAtMs?.let { ProjectLibrary.isExpired(it, now) } == true }) {
                store.deleteForever(row)
                coverFiles(row.projectId).forEach(File::delete)
                coverSource(row.projectId).delete()
            }
        }
        // Preview swaps heavy sources for their proxies as each one finishes.
        viewModelScope.launch { ProxyManager.ready.collect { preview.proxies = it } }
        // Reverse / stabilize / smooth slow-mo results swap the clip's media in one undo step (P2-18).
        viewModelScope.launch {
            ClipJobs.status.collect { s ->
                when (s) {
                    is ClipJobs.Status.Done -> applyClipJob(s)
                    is ClipJobs.Status.Failed -> { toast("Couldn't finish: ${s.reason}"); ClipJobs.clear(); finishPolish() }
                    else -> Unit
                }
            }
        }
        // Offline captions land as normal, editable caption clips in one undo step (P3-01).
        viewModelScope.launch {
            AutoCaptions.status.collect { s ->
                when (s) {
                    is AutoCaptions.Status.Done -> applyAutoCaptions(s)
                    is AutoCaptions.Status.Failed -> { toast("Auto captions: ${s.reason}"); AutoCaptions.clear() }
                    else -> Unit
                }
            }
        }
    }

    // ---- Projects -------------------------------------------------------------------------------------------

    /** Folder new projects are created in; null until the user picks one (asked once, then remembered). */
    val projectsFolder: Uri? get() = store.projectsFolder

    fun setProjectsFolder(tree: Uri) = store.setProjectsFolder(tree)

    /** "New project" from the media picker: creates the project in [parentTree] and imports [uris] into it. */
    fun newProjectWith(parentTree: Uri, uris: List<Uri>) = launchBusy {
        // Media is placed before the project opens, so the editor starts with the clips already on the timeline
        // instead of racing the import against opening (picked videos used to go missing until imported again).
        val batch = if (uris.isEmpty()) null else importer.import(uris) { busyProgress("Adding media ${minOf(it + 1, uris.size)} of ${uris.size}", it, uris.size) }
        val now = System.currentTimeMillis()
        val name = "Project " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(now))
        val empty = ProjectDocument(
            id = UUID.randomUUID().toString(), name = name, createdAtMs = now, modifiedAtMs = now,
            timeline = Timeline.empty(),
        )
        val placed = batch?.let { placeBatch(empty, it, overlay = false, atUs = 0) }
        createProject(parentTree, placed?.document ?: empty)
        if (batch != null) {
            copyTemporary(batch)
            placed?.problems?.takeIf { it.isNotEmpty() }?.let { toast(it.joinToString("\n")) }
        }
    }

    private suspend fun createProject(parentTree: Uri, doc: ProjectDocument) {
        val uri = try {
            store.create(parentTree, doc)
        } catch (e: Exception) {
            store.forgetProjectsFolder()
            throw IllegalStateException("Could not create the project there. Tap New project to pick a folder again.", e)
        }
        openLoaded(uri, doc, null)
    }

    fun open(bundleUri: Uri) = launchBusy {
        val opened = store.open(bundleUri)
        val note = when {
            opened.recoveredFromJournal -> "Restored unsaved changes"
            opened.recoveredFromBackup -> "project.json was damaged; opened the last good save"
            else -> null
        }
        openLoaded(bundleUri, opened.document, note, HistoryCodec.decode(store.loadHistory(bundleUri), opened.document))
    }

    fun close() {
        flushSave()
        // Leaving the editor is a natural point to back up; the wait lets the final save land first.
        backUpIfDue(CLOSE_BACKUP_DELAY_MS)
        preview.pause()
        positionJob?.cancel()
        _state.value = EditorUiState()
    }

    private fun openLoaded(uri: Uri, doc: ProjectDocument, note: String?, history: History<ProjectDocument> = History(present = doc)) {
        _state.value = EditorUiState(history = history, bundleUri = uri, message = note)
        // New state starts at the default frame shape (or the one the project was made for, e.g. Shorts).
        AspectRatio.entries.firstOrNull { it.name == doc.outputAspect }
            ?.let { a -> _state.update { it.copy(exportSettings = it.exportSettings.copy(aspect = a)) } }
        syncOriginalFrame(doc)
        preview.setPlan(planFor(doc))
        preview.seekTo(0)
        locateMedia(offerRelink = true)
        // Captions finished while another project was open.
        (AutoCaptions.status.value as? AutoCaptions.Status.Done)?.let(::applyAutoCaptions)
        (ClipJobs.status.value as? ClipJobs.Status.Done)?.let(::applyClipJob)
        positionJob?.cancel()
        positionJob = viewModelScope.launch {
            // The playhead follows the player while it plays, and once more when it stops, so it rests where
            // playback ended. While paused, scrubbing owns the playhead.
            preview.positionUpdates().collect { (pos, playing) ->
                _state.update { s ->
                    when {
                        playing || s.isPlaying -> {
                            val at = pos.coerceIn(0, s.document?.timeline?.durationUs ?: pos)
                            if (s.playheadUs == at && s.isPlaying == playing) s else s.copy(playheadUs = at, isPlaying = playing)
                        }
                        else -> s
                    }
                }
            }
        }
    }

    // ---- Import ---------------------------------------------------------------------------------------------

    fun import(uris: List<Uri>) = launchBusy { importNow(uris, overlay = false) }

    /** Lane picked with a track header's +: the next import lands there when it fits. Cleared by that import. */
    private var targetTrackId: String? = null

    fun importTo(trackId: String) { targetTrackId = trackId }

    /** Adds photos/videos as picture-in-picture layers at the playhead (P2-05) and selects the first one. */
    fun importOverlay(uris: List<Uri>) = launchBusy { importNow(uris, overlay = true) }

    private suspend fun importNow(uris: List<Uri>, overlay: Boolean) {
        val target = targetTrackId.also { targetTrackId = null }
        if (uris.isEmpty()) return
        val batch = importer.import(uris) { busyProgress("Adding media ${minOf(it + 1, uris.size)} of ${uris.size}", it, uris.size) }
        val doc = currentDoc() ?: return
        val placed = placeBatch(doc, batch, overlay, _state.value.playheadUs, target) ?: return
        commit(placed.document)
        if (overlay) placed.newClipIds.firstOrNull()?.let(::select)
        copyTemporary(batch)
        if (placed.problems.isNotEmpty()) toast(placed.problems.joinToString("\n"))
    }

    private class Placed(val document: ProjectDocument, val newClipIds: List<String>, val problems: List<String>)

    /** Puts an imported [batch] into [doc] at [atUs]; null (with a toast) when the edit is refused. */
    private fun placeBatch(doc: ProjectDocument, batch: MediaImporter.Batch, overlay: Boolean, atUs: Long, trackId: String? = null): Placed? {
        val newId = { UUID.randomUUID().toString() }
        val placed = try {
            if (overlay) {
                ImportPlanner.placeOverlay(doc, batch.media, atUs, trackId, newId)
            } else {
                ImportPlanner.place(doc, batch.media, atUs, trackId, newId)
            }
        } catch (e: EditException) {
            // Insert/Overwrite can refuse, e.g. a cut too close to a clip edge (P2-17).
            toast("Couldn't add media here: ${e.message}")
            return null
        }
        var next = placed.document
        val problems = (batch.errors + placed.skipped.map { "${it.displayName} has no duration" }).toMutableList()
        batch.subtitles.forEach { (name, cues) ->
            try {
                val (withCues, added) = Captions.import(next, cues, ::newId)
                next = withCues
                if (added < cues.size) problems += "$name: ${cues.size - added} overlapping cues skipped"
            } catch (e: EditException) {
                problems += "$name: ${e.message}"
            }
        }
        return Placed(next, placed.newClipIds, problems)
    }

    /** Files shared by some apps (e.g. Google Photos) are only readable until the app closes: copy them in now. */
    private suspend fun copyTemporary(batch: MediaImporter.Batch) {
        val bundle = _state.value.bundleUri ?: return
        val doc = currentDoc() ?: return
        val todo = batch.media.filter { it.id in batch.temporary }.associate { it.id to it.originalUri }
        if (todo.isEmpty()) return
        val (copied, failed) = locator.collect(bundle, doc, todo) { done, total -> toast("Copying into project $done of $total") }
        val paths = copied.media.filter { it.id in todo && it.bundledPath != null }.associate { it.id to it.bundledPath }
        // The user may have edited while copying: apply only the new bundle paths to the document as it is now.
        val now = currentDoc() ?: return
        val next = now.copy(media = now.media.map { m -> paths[m.id]?.let { m.copy(bundledPath = it) } ?: m })
        _state.update { s -> s.copy(history = s.history?.replace(next)) }
        onDocumentChanged(next)
        locateMedia()
        if (failed > 0) toast("$failed files from other apps could not be copied and may go missing after a restart")
    }

    /** Subtitle cues go on the first subtitle track as one clip per cue; overlapping cues are clipped. */

    // ---- Playback -------------------------------------------------------------------------------------------

    fun togglePlay() {
        val wasPlaying = preview.wantsToPlay
        preview.togglePlay()
        if (wasPlaying) return
        // Diagnostics: a Play that starts nothing says what the player is doing instead of staying silent.
        val from = preview.positionUs
        viewModelScope.launch {
            delay(1_500)
            if (!preview.isPlaying && preview.positionUs == from) toast("Play is stuck: ${preview.describe()}")
        }
    }

    fun seekTo(timeUs: Long) {
        val doc = currentDoc() ?: return
        val t = doc.timeline.frameRate.snap(timeUs.coerceIn(0, doc.timeline.durationUs))
        _state.update { it.copy(playheadUs = t) }
        preview.seekTo(t)
    }

    /**
     * Freeze frame (P2-18): the selected main-track video's frame at the playhead becomes a 3 s still, inserted
     * there (the clip splits and later clips move along). Copied into the project like media from other apps.
     */
    fun freezeFrame() {
        val doc = currentDoc() ?: return
        val playhead = _state.value.playheadUs
        val found = _state.value.selectedClipId?.let { id -> runCatching { doc.timeline.findClip(id) }.getOrNull() }
        val (track, clip) = found ?: return toast("Select a video clip first")
        val media = doc.mediaById(clip.mediaId)
        if (track.kind != TrackKind.VIDEO || media?.kind != MediaKind.VIDEO) return toast("Freeze works on main-track videos")
        if (playhead !in clip) return toast("Move the playhead over the clip")
        viewModelScope.launch {
            val ref = try {
                withContext(Dispatchers.IO) {
                    FrameGrabber.freeze(getApplication<Application>(), Uri.parse(media.bundledPath ?: media.originalUri), clip.sourceAt(playhead), media.displayName)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch toast("Couldn't freeze this frame: ${e.message}")
            }
            val now = currentDoc() ?: return@launch
            // The user may have edited or moved while the frame was read: only insert if nothing changed.
            val same = runCatching { now.timeline.findClip(clip.id).second }.getOrNull() == clip && _state.value.playheadUs == playhead
            if (!same) return@launch toast("The timeline changed; tap Freeze again")
            val placed = try {
                ImportPlanner.place(now.copy(timeline = now.timeline.copy(editMode = EditMode.INSERT)), listOf(ref), playhead) { UUID.randomUUID().toString() }
            } catch (e: EditException) {
                return@launch toast("Couldn't freeze here: ${e.message}")
            }
            commit(placed.document.copy(timeline = placed.document.timeline.copy(editMode = now.timeline.editMode)))
            placed.newClipIds.firstOrNull()?.let(::select)
            copyTemporary(MediaImporter.Batch(listOf(ref), emptyList(), emptyList(), emptyList(), temporary = setOf(ref.id)))
        }
    }

    /**
     * Find beats (N-03): beat markers over [clipId]'s range from its waveform, every [every]th beat. Replaces earlier
     * beat marks in that range, keeps the user's own markers; markers are snap targets, so cuts land on the beat.
     */
    fun markBeats(clipId: String, wf: Waveform, every: Int) {
        val clip = currentDoc()?.let { d -> runCatching { d.timeline.findClip(clipId).second }.getOrNull() } ?: return
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { Beats.detect(wf, clip.sourceStartUs, clip.sourceEndUs) }
                ?: return@launch toast("No steady beat found in this clip")
            val times = Beats.onTimeline(clip, r.beatsUs, every)
            edit { Beats.setMarkers(it, clip.startUs, clip.endUs, times, ::newId) }
            toast("${times.size} beat marks · ${r.bpm.roundToInt()} BPM")
        }
    }

    fun clearBeats() = edit(Beats::clear)

    /** Scene scan (N-41): sudden changes and camera moves of a video clip, marked on the ruler; result kept for the sheet. */
    data class SceneScanUi(val progress: Float? = null, val clipId: String? = null, val result: dev.itedit.core.project.SceneChanges.Result? = null)

    val sceneScan = MutableStateFlow(SceneScanUi())

    fun scanScenes(clipId: String, sensitivity: Float) {
        val doc = currentDoc() ?: return
        val clip = runCatching { doc.timeline.findClip(clipId).second }.getOrNull() ?: return
        val media = _state.value.playable?.mediaById(clip.mediaId)?.takeIf { it.kind == MediaKind.VIDEO } ?: return toast("Scene scan works on video clips")
        sceneScan.value = SceneScanUi(0f, clipId)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.Default) {
                    val sigs = dev.itedit.core.media.SceneScanner.scan(getApplication(), Uri.parse(media.bundledPath ?: media.originalUri), clip.sourceStartUs, clip.sourceEndUs) { p ->
                        sceneScan.update { it.copy(progress = p) }
                    }
                    dev.itedit.core.project.SceneChanges.analyze(sigs, sensitivity)
                }
            }.onSuccess { r ->
                sceneScan.value = SceneScanUi(null, clipId, r)
                val marks = r.changes.map { clip.timelineAt(it.timeUs) to "${dev.itedit.core.project.SceneMarks.CHANGE} ${it.kind.label}" }
                edit { dev.itedit.core.project.SceneMarks.set(it, dev.itedit.core.project.SceneMarks.CHANGE, clip.startUs, clip.endUs, marks, ::newId) }
                toast("${r.changes.size} sudden changes · ${r.scenes.size} scenes")
            }.onFailure {
                sceneScan.value = SceneScanUi()
                toast("Couldn't scan this clip: ${it.message ?: "unreadable video"}")
            }
        }
    }

    /** Marks B-roll cutaway spots (timeline time) with their picture keywords. */
    fun markBroll(clipId: String, slots: List<dev.itedit.core.project.Matching.BrollSlot>) {
        val clip = currentDoc()?.let { d -> runCatching { d.timeline.findClip(clipId).second }.getOrNull() } ?: return
        val marks = slots.map { clip.startUs + it.startUs to "${dev.itedit.core.project.SceneMarks.BROLL} ${it.query}" }
        edit { dev.itedit.core.project.SceneMarks.set(it, dev.itedit.core.project.SceneMarks.BROLL, clip.startUs, clip.endUs, marks, ::newId) }
        toast("${slots.size} B-roll spots marked")
    }

    fun clearSceneMarks() = edit(dev.itedit.core.project.SceneMarks::clear)

    /** Real SFX add-on: a sound from the bundled CC0 pack on every change found by the last scan of [clipId], on audio lanes. */
    fun addSoundDesign(clipId: String) {
        val clip = currentDoc()?.let { d -> runCatching { d.timeline.findClip(clipId).second }.getOrNull() } ?: return
        val result = sceneScan.value.takeIf { it.clipId == clipId }?.result ?: return toast("Scan the clip first")
        val tl = currentDoc()!!.timeline
        val span = clip.startUs until clip.endUs
        val titles = tl.tracks.filter { it.kind == dev.itedit.core.timeline.TrackKind.TEXT }.flatMap { t -> t.clips.map { it.startUs } }.filter { it in span }
        val transitions = tl.tracks.filter { it.kind == dev.itedit.core.timeline.TrackKind.VIDEO }.flatMap { t ->
            t.clips.flatMap { c -> listOfNotNull(c.transitionOut?.let { c.endUs - it.durationUs / 2 }, c.transitionHead?.let { c.startUs }) }
        }.filter { it in span }
        val cues = dev.itedit.core.project.SoundDesign.plan(result.changes, { clip.timelineAt(it) }, dev.itedit.core.project.SoundDesign.extraEvents(titles, transitions))
        if (cues.isEmpty()) return toast("No changes found to put sounds on")
        launchBusy {
            val refs = withContext(Dispatchers.IO) { dev.itedit.feature.editor.SoundDesignPack.refs(getApplication()) }
            var doc = currentDoc() ?: return@launchBusy
            var placed = 0
            for (cue in cues) {
                val ref = refs[cue.sound] ?: continue
                val r = try {
                    dev.itedit.core.project.ImportPlanner.place(doc, listOf(ref), cue.timeUs) { UUID.randomUUID().toString() }
                } catch (e: EditException) {
                    continue
                }
                val id = r.newClipIds.firstOrNull() ?: continue
                doc = r.document.copy(timeline = dev.itedit.core.timeline.Edits.setProp(r.document.timeline, id, dev.itedit.core.timeline.Prop.VOLUME, cue.timeUs, cue.volume))
                placed++
            }
            if (placed == 0) return@launchBusy toast("Couldn't place the sounds")
            val fresh = refs.values.filter { r -> doc.media.any { it.id == r.id && it.bundledPath == null } }
            commit(doc)
            toast("$placed sounds placed on audio lanes")
            copyTemporary(MediaImporter.Batch(fresh, emptyList(), emptyList(), emptyList(), temporary = fresh.map { it.id }.toSet()))
        }
    }


    /** Cut to beats: main-track cuts within half a second of a beat mark move onto it (one undo step). */
    fun snapCutsToBeats() {
        val media = currentDoc()?.media.orEmpty().associateBy { it.id }
        val available = { mediaId: String ->
            media[mediaId]?.takeIf { it.kind != MediaKind.IMAGE && it.durationUs > 0 }?.durationUs ?: Long.MAX_VALUE
        }
        var moved = 0
        edit { t -> Beats.snapCuts(t, 500_000, available).let { moved = it.second; it.first } }
        toast(if (moved > 0) "$moved cuts moved onto the beat" else "No cut is near a beat mark. Mark beats first.")
    }

    /** Voiceover (N-01): a finished take goes on a free audio lane at [atUs] and is copied into the project. */
    fun addVoiceover(ref: MediaRef, atUs: Long) = launchBusy {
        val doc = currentDoc() ?: return@launchBusy
        val placed = try {
            ImportPlanner.place(doc, listOf(ref), atUs) { UUID.randomUUID().toString() }
        } catch (e: EditException) {
            return@launchBusy toast("Couldn't add the voiceover: ${e.message}")
        }
        commit(placed.document)
        placed.newClipIds.firstOrNull()?.let(::select)
        copyTemporary(MediaImporter.Batch(listOf(ref), emptyList(), emptyList(), emptyList(), temporary = setOf(ref.id)))
    }

    /** Auto dubbing: the takes go on one new audio lane and the original sound is set to [duckTo] (null keeps it), one undo step. [also] may change the document too (the translated captions). */
    fun addDub(takes: List<Dubbing.Take>, duckTo: Float?, also: (ProjectDocument) -> ProjectDocument = { it }) = launchBusy {
        val doc = currentDoc() ?: return@launchBusy
        var next = Dubbing.place(doc, takes, "dub-" + newId().take(6), ::newId)
        if (duckTo != null) next = Dubbing.duckOriginal(next, duckTo)
        commit(also(next))
        copyTemporary(MediaImporter.Batch(takes.map { it.ref }, emptyList(), emptyList(), emptyList(), temporary = takes.map { it.ref.id }.toSet()))
        toast("Dub added on its own audio lane")
    }

    /**
     * Stock B-roll: a downloaded clip goes on an overlay lane at [atUs], full-frame and muted, cut to [maxUs] when that is
     * positive (the length of the B-roll spot).
     */
    fun addStockClip(file: File, atUs: Long, maxUs: Long) = launchBusy {
        val batch = importer.import(listOf(Uri.fromFile(file))) { }
        val ref = batch.media.firstOrNull() ?: return@launchBusy toast(batch.errors.firstOrNull() ?: "Couldn't read the clip")
        val doc = currentDoc() ?: return@launchBusy
        val cut = if (maxUs > 0 && ref.durationUs > maxUs) ref.copy(durationUs = maxUs) else ref
        val placed = try {
            ImportPlanner.placeOverlay(doc, listOf(cut), atUs) { UUID.randomUUID().toString() }
        } catch (e: EditException) {
            return@launchBusy toast("Couldn't add the clip: ${e.message}")
        }
        val id = placed.newClipIds.firstOrNull() ?: return@launchBusy toast("Couldn't add the clip")
        val clip = placed.document.timeline.findClip(id).second
        val timeline = Edits.setProps(placed.document.timeline, id, clip.startUs, mapOf(Prop.SCALE to 1f, Prop.VOLUME to 0f))
        commit(placed.document.copy(timeline = timeline, media = placed.document.media.map { if (it.id == ref.id) ref else it }))
        select(id)
    }

    /** Subtitle tools (N-32): rewrites one subtitle track's cues in one undo step. */
    fun editCues(trackId: String, done: String, transform: (List<SubtitleCue>) -> List<SubtitleCue>) {
        val doc = currentDoc() ?: return
        try {
            val before = Captions.rawCues(doc, trackId)
            val (next, added) = Captions.replaceCues(doc, trackId, transform(before), ::newId)
            commit(next)
            toast(if (added < before.size) "$done · ${before.size - added} cues didn't fit" else done)
        } catch (e: EditException) {
            toast(e.message ?: "Couldn't change the captions")
        }
    }

    /** Renders a reversed, stabilized or smoothed copy of the selected clip with FFmpeg in the background (P2-18). */
    fun processClip(clipId: String, process: ClipProcess, target: UpscaleTarget = UpscaleTarget.HD) {
        val doc = currentDoc() ?: return
        val playable = _state.value.playable ?: return
        val (track, clip) = runCatching { doc.timeline.findClip(clipId) }.getOrNull() ?: return
        val media = playable.mediaById(clip.mediaId)?.takeIf {
            it.kind == MediaKind.VIDEO || (process.audioOnly && it.kind == MediaKind.AUDIO) || (process.imageOk && it.kind == MediaKind.IMAGE)
        } ?: return toast(if (process.audioOnly) "${process.label} works on clips with sound" else "${process.label} works on video clips")
        if (process.imageOk) {
            if (Upscaling.targetSize(media.width, media.height, target) == null) return toast("Already ${target.label} or larger")
            val limit = Upscaling.maxAiVideoUs(target)
            if (process == ClipProcess.UPSCALE_AI && media.kind == MediaKind.VIDEO && clip.sourceDurationUs > limit) {
                return toast("AI upscale takes clips up to ${limit / 1_000_000} s: trim it or use Fast")
            }
        }
        if (track.locked) return toast("Track ${track.id} is locked")
        if (process == ClipProcess.SMOOTH_SLOWMO && clip.speed.factor >= 1f) return toast("Slow the clip below 1x first (Speed)")
        if (ClipJobs.isRunning) return toast("Another clip is still being processed")
        flushSave()
        ClipJobs.start(
            getApplication(),
            ClipJobs.Request(doc.id, clip.id, process, media, media.originalUri, clip.sourceStartUs, clip.sourceEndUs, clip.speed.factor.toDouble(), target),
        )
        toast("${process.label}: working in the background")
    }

    private fun applyClipJob(done: ClipJobs.Status.Done) {
        val doc = currentDoc()
        if (doc == null || doc.id != done.request.docId) return
        ClipJobs.clear()
        val clip = runCatching { doc.timeline.findClip(done.request.clipId).second }.getOrNull()
        if (clip == null || clip.sourceStartUs != done.request.sourceStartUs || clip.sourceEndUs != done.request.sourceEndUs ||
            clip.mediaId != done.request.media.id
        ) { finishPolish(); return toast("The clip changed while it was processed; nothing was replaced") }
        val next = try {
            ClipProcessing.apply(doc, clip.id, done.media, keepRange = done.request.process.audioOnly)
        } catch (e: EditException) {
            finishPolish()
            return toast(e.message ?: "Couldn't apply")
        }
        commit(next)
        toast("${done.request.process.label} done")
        polishRun?.let { it.commits++; nextPolishStep() }
        viewModelScope.launch {
            copyTemporary(MediaImporter.Batch(listOf(done.media), emptyList(), emptyList(), emptyList(), temporary = setOf(done.media.id)))
        }
    }

    // ---- One-tap Polish: sound + colour (+ steady) in one undo step ----------------------------------------------

    /** What the Polish sheet shows: the colour suggestion for [clipId] (null = already balanced), and the running step. */
    data class PolishUi(
        val clipId: String? = null, val analysing: Boolean = false, val suggestion: ColorAdjust? = null,
        val previewing: Boolean = false, val stage: String? = null,
    )

    private class PolishRun(val clipId: String, val before: ProjectDocument, val steps: ArrayDeque<ClipProcess>, var commits: Int = 0)

    val polishUi = MutableStateFlow(PolishUi())
    private var polishRun: PolishRun? = null
    private var polishBase: ProjectDocument? = null

    /** Measures the clip's brightness and spread on this phone to suggest the colour step. */
    fun polishAnalyse(clipId: String) {
        val doc = currentDoc() ?: return
        val clip = runCatching { doc.timeline.findClip(clipId).second }.getOrNull() ?: return
        val media = _state.value.playable?.mediaById(clip.mediaId)?.takeIf { it.kind == MediaKind.VIDEO }
        if (media == null) { polishUi.value = PolishUi(clipId); return }
        polishUi.value = PolishUi(clipId, analysing = true)
        viewModelScope.launch {
            val suggestion = runCatching {
                withContext(Dispatchers.Default) {
                    val sigs = dev.itedit.core.media.SceneScanner.scan(getApplication(), Uri.parse(media.bundledPath ?: media.originalUri), clip.sourceStartUs, clip.sourceEndUs)
                    dev.itedit.core.project.Polish.autoColor(sigs.map { it.luma }, clip.color)
                }
            }.getOrNull()
            polishUi.update { if (it.clipId == clipId) it.copy(analysing = false, suggestion = suggestion) else it }
        }
    }

    /** Shows (or removes) the suggested colour live on the preview; nothing is recorded until Polish runs. */
    fun polishPreview(on: Boolean) {
        val ui = polishUi.value
        val id = ui.clipId ?: return
        if (on) {
            val colour = ui.suggestion ?: return
            if (polishBase == null) polishBase = currentDoc()
            previewEdit { Edits.setColor(it, id, colour) }
        } else {
            polishBase?.let { base -> _state.update { it.copy(history = it.history?.replace(base)) } }
            polishBase = null
        }
        currentDoc()?.let { preview.setPlan(planFor(it)) }
        polishUi.update { it.copy(previewing = on) }
    }

    /** Sheet closed: drop an unapplied colour preview. */
    fun polishClose() {
        if (polishUi.value.previewing) polishPreview(false)
        if (polishRun == null) polishUi.value = PolishUi()
    }

    fun polish(clipId: String, choice: dev.itedit.core.project.Polish.Choice) {
        if (polishRun != null || ClipJobs.isRunning) return toast("Another clip is still being processed")
        if (polishUi.value.previewing) polishPreview(false)
        val doc = currentDoc() ?: return
        val (track, clip) = runCatching { doc.timeline.findClip(clipId) }.getOrNull() ?: return
        if (track.locked) return toast("Track ${track.id} is locked")
        val media = doc.mediaById(clip.mediaId) ?: return
        val steps = ArrayDeque<ClipProcess>()
        if (choice.steady && media.kind == MediaKind.VIDEO) steps += ClipProcess.STABILIZE
        if (choice.sound && media.kind != MediaKind.IMAGE && media.audioSampleRate > 0) steps += ClipProcess.POLISH_SOUND
        val colour = polishUi.value.suggestion.takeIf { choice.colour && polishUi.value.clipId == clipId }
        if (steps.isEmpty() && colour == null) return toast("Nothing to polish: pick a step this clip can use")
        flushSave()
        val run = PolishRun(clipId, doc, steps)
        polishRun = run
        if (colour != null) {
            commit(doc.copy(timeline = Edits.setColor(doc.timeline, clipId, colour)))
            run.commits++
        }
        nextPolishStep()
    }

    private fun nextPolishStep() {
        val run = polishRun ?: return
        val doc = currentDoc() ?: return finishPolish()
        val process = run.steps.removeFirstOrNull() ?: return finishPolish(done = true)
        val clip = runCatching { doc.timeline.findClip(run.clipId).second }.getOrNull() ?: return finishPolish()
        val media = doc.mediaById(clip.mediaId) ?: return finishPolish()
        polishUi.update { it.copy(stage = process.label) }
        ClipJobs.start(
            getApplication(),
            ClipJobs.Request(doc.id, clip.id, process, media, media.originalUri, clip.sourceStartUs, clip.sourceEndUs, clip.speed.factor.toDouble()),
        )
    }

    /** Ends the run and folds everything it changed into one undo step (skipped when something else was edited meanwhile). */
    private fun finishPolish(done: Boolean = false) {
        val run = polishRun ?: return
        polishRun = null
        _state.update { s -> s.copy(history = s.history?.squash(run.commits, run.before)) }
        polishUi.update { it.copy(stage = null) }
        if (done) toast("Polished: one undo step takes it all back")
    }

    // ---- Quick / Pro mode (P2-15) ----------------------------------------------------------------------------

    private val uiPrefs = app.getSharedPreferences("editor_ui", android.content.Context.MODE_PRIVATE)
    private val _proMode = MutableStateFlow(uiPrefs.getBoolean("pro", true))
    val proMode: StateFlow<Boolean> = _proMode.asStateFlow()

    fun setProMode(pro: Boolean) {
        _proMode.value = pro
        uiPrefs.edit().putBoolean("pro", pro).apply()
    }

    private val _adaptiveTools = MutableStateFlow(uiPrefs.getBoolean("adaptive_tools", true))
    val adaptiveTools: StateFlow<Boolean> = _adaptiveTools.asStateFlow()
    private val _focusMode = MutableStateFlow(uiPrefs.getBoolean("focus_mode", false))
    val focusMode: StateFlow<Boolean> = _focusMode.asStateFlow()

    fun setAdaptiveTools(on: Boolean) { _adaptiveTools.value = on; uiPrefs.edit().putBoolean("adaptive_tools", on).apply() }
    fun setFocusMode(on: Boolean) { _focusMode.value = on; uiPrefs.edit().putBoolean("focus_mode", on).apply() }

    /** Adds a marker at the playhead, or removes the one there (P2-17). */
    fun toggleMarker() = edit { Edits.toggleMarker(it, _state.value.playheadUs, java.util.UUID.randomUUID().toString()) }

    fun jumpToMarker(forward: Boolean) {
        val t = currentDoc()?.timeline ?: return
        val m = Edits.adjacentMarker(t, _state.value.playheadUs, forward)
        if (m == null) toast(if (t.markers.isEmpty()) "No markers yet: tap ⚑ Marker" else "No more markers that way") else seekTo(m.timeUs)
    }

    /** Moves the playhead to where sound next starts (or last started), skipping pauses, so Split can be tapped there. */
    fun jumpToSound(forward: Boolean, waveformOf: (Clip) -> Waveform?) {
        val t = currentDoc()?.timeline ?: return
        val starts = Silences.soundStarts(t, waveformOf)
        val at = _state.value.playheadUs
        val to = if (forward) Silences.nextSoundStart(starts, at) else Silences.prevSoundStart(starts, at)
        when {
            to != null -> seekTo(to)
            starts.isEmpty() -> toast("No audio found yet. Waveforms may still be loading")
            else -> toast(if (forward) "No more sound starts after this" else "No earlier sound start")
        }
    }

    /** Links a layer or audio clip to the main-track clip under it, or unlinks it (P2-17b). */
    fun toggleAnchor(clipId: String) = edit { t ->
        val linked = t.findClip(clipId).second.anchorId != null
        Edits.setAnchor(t, clipId, null, unlink = linked)
    }

    fun setClipTag(clipId: String, tag: Int?) = edit { Edits.setTag(it, clipId, tag) }

    /** Cuts the chosen pauses from every unlocked track and closes the gaps, in one undo step (P3-03). */
    fun cutSilences(cuts: List<Silences.Cut>) = edit { Silences.apply(it, cuts, ::newId) }

    /** Filler-word cuts (P3-03): the ticked "um"/"uh" ranges, cut and closed up in one undo step. */
    fun cutFillers(cuts: List<Fillers.Cut>) = edit { Fillers.apply(it, cuts, ::newId) }

    /** The ticked steps of a typed or spoken command, as one undo step. */
    fun runSteps(steps: List<dev.itedit.core.project.EditSteps.Step>, silences: (Timeline) -> List<Silences.Cut>) =
        docEdit { dev.itedit.core.project.EditSteps.apply(it, steps, ::newId, silences) }

    /** Script to rough cut (P3-03): the chosen takes become main-track clips in script order, in one undo step. */
    fun buildRoughCut(takes: List<RoughCut.Take>, replace: Boolean) =
        docEdit { it.copy(timeline = RoughCut.build(it, takes, replace, ::newId)) }

    /**
     * Quran verse captions (Q-01): [range] from the Tanzil text, timed to the audio between [startUs] and [endUs], on a
     * new locked subtitle track in Amiri Quran (fetched once if the library has no copy yet).
     */
    fun addQuranCaptions(range: VerseRange, startUs: Long, endUs: Long, maxWords: Int) {
        val doc = currentDoc() ?: return
        val trackId = "quran-" + newId().take(8)
        val font = fonts.fonts.value.firstOrNull { it.family == QuranCaptions.FONT.family }
        val next = try {
            val added = QuranCaptions.add(doc, QuranCaptions.build(doc, range, startUs, endUs, maxWords), range, trackId, ::newId)
            Captions.setStyle(added, trackId, Captions.style(added, trackId).copy(fontKey = font?.key))
        } catch (e: EditException) {
            return toast(e.message ?: "Couldn't add the verses")
        }
        commit(next)
        toast("Verses $range added. Their text is locked.")
        if (font != null) return
        viewModelScope.launch {
            val saved = fonts.downloadOpen(QuranCaptions.FONT).saved.firstOrNull() ?: return@launch
            docEdit { d ->
                if (d.timeline.tracks.none { it.id == trackId }) d
                else Captions.setStyle(d, trackId, Captions.style(d, trackId).copy(fontKey = saved.key))
            }
        }
    }

    /** Moves a video clip's sound to its own audio clip, linked to it, and mutes the picture clip (P2-22). */
    fun splitAudio(clipId: String) = edit { Edits.splitAudio(it, clipId, ::newId).first }

    fun stepFrames(frames: Int) {
        val fr = currentDoc()?.timeline?.frameRate ?: return
        seekTo(fr.timeOfFrame(fr.frameAt(_state.value.playheadUs) + frames))
    }

    fun setZoom(pxPerSecond: Float) = _state.update { it.copy(pxPerSecond = pxPerSecond.coerceIn(MIN_PX_PER_S, MAX_PX_PER_S)) }

    /**
     * Fit the whole project into [widthPx] of timeline. The playhead is fixed at the center, so it moves to the
     * middle of the project; the timeline then runs edge to edge.
     */
    fun fitToWidth(widthPx: Float) {
        val duration = currentDoc()?.timeline?.durationUs ?: return
        if (duration <= 0 || widthPx <= 0f) return
        setZoom(widthPx * FIT_FILL / (duration / 1_000_000f))
        seekTo(duration / 2)
    }

    /** Adds an empty lane of [kind] (P2-17 "6+6 tracks"). */
    fun addTrack(kind: TrackKind) = edit { Edits.addTrack(it, kind, kind.name.first().lowercase() + "-" + newId().take(8)) }

    fun removeTrack(trackId: String) = edit { Edits.removeTrack(it, trackId) }

    // ---- Selection and edits --------------------------------------------------------------------------------

    fun select(clipId: String?) {
        // In multi-select a tap adds or removes the clip; tapping empty space does nothing.
        if (_state.value.multiSelect != null) {
            clipId?.let(::toggleMulti)
            return
        }
        _state.update { it.copy(selectedClipId = clipId) }
    }

    // ---- Multi-select: pick several clips and captions, then act on all of them ----------------------------

    /** Starts multi-select with the selected clip (if any) already picked. */
    fun startMultiSelect() = _state.update { withMulti(it, setOfNotNull(it.selectedClipId)) }

    /**
     * Sets the multi-selection. When exactly one video, photo or audio clip is picked it also stays the selected clip,
     * so the clip tool rail and quick tools work for it as for a normal tap.
     */
    private fun withMulti(s: EditorUiState, picked: Set<String>): EditorUiState {
        val only = picked.singleOrNull()?.takeIf { id ->
            val clip = currentDoc()?.timeline?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == id }
            clip != null && currentDoc()?.mediaById(clip.mediaId) != null && !Captions.isCaption(clip)
        }
        return s.copy(multiSelect = picked, selectedClipId = only)
    }

    /**
     * After a tool sheet edited [leadId], copies that one setting ([part]: speed, filters or audio) to the other picked
     * clips in one undo step. Clips the setting can't apply to (a photo has no speed or audio) are skipped.
     */
    fun copyPartToPicked(leadId: String, part: PresetPart) {
        val ids = _state.value.multiSelect.orEmpty() - leadId
        if (ids.isEmpty()) return
        val lead = currentDoc()?.timeline?.tracks?.flatMap { it.clips }?.firstOrNull { it.id == leadId } ?: return
        val preset = Presets.capture("Batch", lead, setOf(part))
        edit { tl ->
            val targets = Batch.editable(tl, ids).filter { id -> !Captions.isCaption(tl.findClip(id).second) }
            Presets.apply(tl, targets, preset)
        }
        toast("Applied to ${ids.size + 1} clips")
    }

    /** Splits every picked clip that spans the playhead (one undo step). */
    fun splitMulti() {
        val ids = _state.value.multiSelect?.takeIf { it.isNotEmpty() } ?: return
        val at = _state.value.playheadUs
        edit { tl ->
            Batch.editable(tl, ids).fold(tl) { t, id ->
                val c = runCatching { t.findClip(id).second }.getOrNull()
                if (c != null && at > c.startUs && at < c.endUs) Links.split(t, id, at, ::newId, ::newId) else t
            }
        }
    }

    fun endMultiSelect() = _state.update { it.copy(multiSelect = null) }

    fun toggleMulti(clipId: String) = _state.update { s ->
        val set = s.multiSelect ?: return@update s
        withMulti(s, if (clipId in set) set - clipId else set + clipId)
    }

    /** Picks every clip of [kinds] (all lanes when null); a second tap with everything picked clears it. */
    fun selectAllMulti(kinds: Set<TrackKind>? = null) {
        val all = currentDoc()?.timeline?.tracks.orEmpty().filter { kinds == null || it.kind in kinds }
            .flatMap { it.clips }.mapTo(LinkedHashSet()) { it.id }
        _state.update { s -> withMulti(s, if (s.multiSelect == all) emptySet() else all) }
    }

    /** Picks every clip on the lane of the clips already picked (the last one picked decides); a second tap clears. */
    fun selectAllInLane() {
        val tracks = currentDoc()?.timeline?.tracks.orEmpty()
        val picked = _state.value.multiSelect.orEmpty()
        val lane = picked.lastOrNull()?.let { id -> tracks.firstOrNull { t -> t.clips.any { it.id == id } } }
        if (lane == null) { toast("Tap a clip first, then All picks its lane"); return }
        val all = lane.clips.mapTo(LinkedHashSet()) { it.id }
        _state.update { s -> withMulti(s, if (s.multiSelect == all) emptySet() else all) }
    }

    /** Lane menu: picks every clip on [trackId] (or on all lanes when null) and shows the multi-select bar. */
    fun selectClips(trackId: String?) {
        val ids = currentDoc()?.timeline?.tracks.orEmpty().filter { trackId == null || it.id == trackId }
            .flatMap { it.clips }.mapTo(LinkedHashSet()) { it.id }
        if (ids.isEmpty()) { toast("No clips to select"); return }
        _state.update { withMulti(it, ids) }
    }

    /** Lane menu: deletes the multi-selection, or the single selected clip. */
    fun deletePicked() {
        val s = _state.value
        when {
            !s.multiSelect.isNullOrEmpty() -> deleteMulti()
            s.selectedClipId != null -> deleteSelected()
            else -> toast("Select clips first")
        }
    }

    fun deleteMulti() {
        val ids = _state.value.multiSelect?.takeIf { it.isNotEmpty() } ?: return
        val doc = currentDoc() ?: return
        val skipped = ids.size - Batch.editable(doc.timeline, ids).size
        edit { Batch.delete(it, ids) }
        _state.update { it.copy(multiSelect = emptySet(), selectedClipId = null) }
        if (skipped > 0) toast("$skipped on locked lanes were kept")
    }

    /** One-tap link toggle for the selected clip: unlinks its group, or links it with every clip it overlaps on other unlocked lanes. */
    fun toggleLinkSelected() {
        val id = _state.value.selectedClipId ?: return
        val tl = currentDoc()?.timeline ?: return
        val clip = runCatching { tl.findClip(id).second }.getOrNull() ?: return
        if (clip.linkId != null) {
            edit { Links.unlink(it, setOf(id)) }
            toast("Unlinked")
            return
        }
        val others = tl.tracks.filter { !it.locked }.flatMap { it.clips }
            .filter { it.id != id && it.startUs < clip.endUs && it.endUs > clip.startUs }.map { it.id }
        if (others.isEmpty()) { toast("No overlapping clip on another lane to link"); return }
        edit { Links.link(it, others.toSet() + id, newId()) }
        toast("Linked: split and delete act together")
    }

    /** Links the picked clips so split and delete act on all of them; picking already linked clips unlinks them. */
    fun linkMulti() {
        val ids = _state.value.multiSelect?.takeIf { it.isNotEmpty() } ?: return
        val tl = currentDoc()?.timeline ?: return
        val linked = tl.tracks.flatMap { it.clips }.any { it.id in ids && it.linkId != null }
        edit { if (linked) Links.unlink(it, ids) else Links.link(it, ids, newId()) }
        toast(if (linked) "Unlinked" else "Linked: split and delete now act together")
    }

    fun duplicateMulti() {
        val ids = _state.value.multiSelect?.takeIf { it.isNotEmpty() } ?: return
        edit { Batch.duplicate(it, ids, ::newId) }
    }

    /** Pastes the copied text style onto every picked text clip, or the copied clip look onto every picked video or photo. */
    fun pasteStyleToMulti() {
        val ids = _state.value.multiSelect?.takeIf { it.isNotEmpty() } ?: return
        val copied = _copiedStyle.value ?: return toast("Copy a style first: select one clip, tap More, then Copy style")
        docEdit { doc ->
            val clips = doc.timeline.tracks.filter { !it.locked }.flatMap { it.clips }.filter { it.id in ids && !Captions.isCaption(it) }
            when (copied) {
                is TitleStyle -> clips.filter(Titles::isTitle).ifEmpty { throw EditException("Pick text clips for a text style") }
                    .fold(doc) { d, c ->
                        val now = d.timeline.findClip(c.id).second
                        Branding.restyle(d, c.id, Titles.style(d, now).withLook(copied).copy(
                            animIn = copied.animIn, animOut = copied.animOut, animDurationUs = copied.animDurationUs,
                        ), frameAspect(), ::newId)
                    }
                is ClipPreset -> clips.filterNot(Titles::isTitle).ifEmpty { throw EditException("Pick video or photo clips for that style") }
                    .let { picked -> doc.copy(timeline = Presets.apply(doc.timeline, picked.map { it.id }, copied)) }
                else -> doc
            }
        }
    }

    /** Live drag preview: no undo step yet. */
    fun previewEdit(edit: (Timeline) -> Timeline) = tryEdit(edit, record = false)

    /** Final edit: one undo step. */
    fun edit(edit: (Timeline) -> Timeline) = tryEdit(edit, record = true)

    /** End of a drag: turn the live state into one undo step relative to [before]. */
    fun commitDrag(before: ProjectDocument) {
        val h = _state.value.history ?: return
        if (h.present == before) return
        val after = h.present.copy(modifiedAtMs = System.currentTimeMillis())
        _state.update { it.copy(history = h.replace(before).push(after)) }
        onDocumentChanged(after)
    }

    // ---- Clip properties (P2-02) ----------------------------------------------------------------------------

    private var propDragBefore: ProjectDocument? = null

    /** Live slider update at the playhead; [commitClipPropDrag] turns the whole drag into one undo step. */
    fun previewClipProp(clipId: String, prop: Prop, value: Float) {
        if (propDragBefore == null) propDragBefore = currentDoc()
        previewEdit { Edits.setProp(it, clipId, prop, _state.value.playheadUs, value) }
        currentDoc()?.let { preview.setPlan(planFor(it)) }
    }

    /** Live pinch/drag/rotate on the preview: several props in one preview step. */
    fun previewClipProps(clipId: String, values: Map<Prop, Float>) {
        if (propDragBefore == null) propDragBefore = currentDoc()
        previewEdit { Edits.setProps(it, clipId, _state.value.playheadUs, values) }
        currentDoc()?.let { preview.setPlan(planFor(it)) }
    }

    fun setClipCrop(clipId: String, crop: Crop) = edit { Edits.setCrop(it, clipId, crop) }

    fun commitClipPropDrag() {
        val before = propDragBefore ?: return
        propDragBefore = null
        commitDrag(before)
    }

    fun toggleClipKeyframe(clipId: String, prop: Prop) =
        edit { Edits.toggleKeyframe(it, clipId, prop, _state.value.playheadUs) }

    fun setClipEasing(clipId: String, prop: Prop, easing: Easing) =
        edit { Edits.setEasing(it, clipId, prop, _state.value.playheadUs, easing) }

    /** One-step edit of any prop at the playhead (updates the keyframe there when the prop is keyframed). */
    fun setClipPropNow(clipId: String, prop: Prop, value: Float) =
        edit { Edits.setProp(it, clipId, prop, _state.value.playheadUs, value) }

    /** Value of [prop] at the playhead, keyframes included. */
    fun propAtPlayhead(clip: Clip, prop: Prop): Float = clip.animated(prop).at(clip.sourceAt(_state.value.playheadUs))

    fun setClipCurve(clipId: String, prop: Prop, curve: Bezier?) =
        edit { Edits.setCurve(it, clipId, prop, _state.value.playheadUs, curve) }

    fun setClipFit(clipId: String, fit: Fit) = edit { Edits.setFit(it, clipId, fit) }

    fun resetClipProps(clipId: String) = edit { Edits.resetProps(it, clipId) }

    fun setClipSpeed(clipId: String, speed: Speed) = edit { Edits.setSpeed(it, clipId, speed) }

    val luts = LutLibrary(app)

    private val fxThumbs = FxThumbnails(app, luts)

    /** Picker thumbnail [id] ([FxThumbnails] ids) rendered on a frame of [clip]. */
    suspend fun fxThumb(clip: Clip, id: String): ImageBitmap? =
        fxThumbs.tile(_state.value.playable?.mediaById(clip.mediaId), clip, id)

    fun setClipChromaKey(clipId: String, key: ChromaKey?) = edit { Edits.setChromaKey(it, clipId, key) }

    fun setClipMask(clipId: String, mask: Mask?) = edit { Edits.setMask(it, clipId, mask) }

    fun setExtraMasks(clipId: String, masks: List<Mask>) = edit { Edits.setExtraMasks(it, clipId, masks) }

    fun setCanvas(clipId: String, canvas: Canvas?, wholeTrack: Boolean = false) = edit { Edits.setCanvas(it, clipId, canvas, wholeTrack) }

    // ---- Photo motion (P3-07) ------------------------------------------------------------------------------

    internal val photoMotion = PhotoMotionController(app, viewModelScope, ::toast)
    internal val edgeTam = EdgeTamController(app, viewModelScope, ::toast)
    internal val modnet = ModnetController(app, viewModelScope, ::toast)
    internal val localLlm = LocalLlmController(app, viewModelScope, ::toast)

    fun setClipMotion(
        clipId: String, kenBurns: dev.itedit.core.timeline.KenBurns?, parallax: dev.itedit.core.timeline.Parallax?,
        subjectZoom: dev.itedit.core.timeline.SubjectZoom? = null,
    ) = edit { Edits.setMotion(it, clipId, kenBurns, parallax, subjectZoom) }

    /** Subject zoom (P3-07b): finds the picked subject in the photo, splits it from the background, then sets the zoom. */
    fun pickSubjectZoom(clip: Clip, media: MediaRef, prompt: dev.itedit.core.project.ObjectSelect.Prompt, sensitivity: Float = 0.5f) {
        if (_cutoutBusy.value != null) return
        _cutoutBusy.value = 0
        viewModelScope.launch {
            try {
                val uri = Uri.parse(media.bundledPath ?: media.originalUri)
                val id = withContext(Dispatchers.Default) {
                    val matte = CutoutMattes.buildPicked(
                        getApplication(), media, uri, clip.sourceStartUs, clip.sourceEndUs, clip.sourceStartUs, prompt, sensitivity,
                    ) { _cutoutBusy.value = it }
                    try {
                        dev.itedit.core.media.SubjectZoomLayers.build(getApplication(), media, uri, matte)
                    } catch (e: Exception) {
                        CutoutMattes.delete(getApplication(), matte)
                        throw e
                    }
                    matte
                }
                setClipMotion(clip.id, null, null, (clip.subjectZoom ?: dev.itedit.core.timeline.SubjectZoom(id)).copy(matteId = id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Subject zoom failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _cutoutBusy.value = null
            }
        }
    }

    /** The playable photo behind [clip], or null. */
    fun photoOf(clip: Clip): MediaRef? = _state.value.playable?.mediaById(clip.mediaId)?.takeIf { it.kind == MediaKind.IMAGE }

    /** Makes the depth layers [p] needs (if missing), then sets parallax on the clip. */
    fun applyParallax(clipId: String, p: dev.itedit.core.timeline.Parallax) {
        val clip = currentDoc()?.timeline?.let { t -> runCatching { t.findClip(clipId).second }.getOrNull() } ?: return
        val media = photoOf(clip) ?: return toast("Parallax works on photos")
        photoMotion.prepare(media, p) { setClipMotion(clipId, null, p) }
    }

    fun setClipAudioFx(clipId: String, fx: AudioFx) = edit { Edits.setAudioFx(it, clipId, fx) }

    fun setClipBlend(clipId: String, mode: dev.itedit.core.timeline.BlendMode) = edit { Edits.setBlend(it, clipId, mode) }

    fun addSpot(clipId: String, kind: SpotKind) =
        edit { Edits.addSpot(it, clipId, kind, UUID.randomUUID().toString(), UUID.randomUUID().toString()) }

    fun setClipAnimation(clipId: String, phase: AnimPhase, anim: ClipAnim?) = edit { Edits.setClipAnimation(it, clipId, phase, anim) }

    fun setClipTransition(clipId: String, transition: Transition?) = edit { Edits.setTransition(it, clipId, transition) }

    fun setHeadTransition(clipId: String, transition: Transition?) = edit { Edits.setHeadTransition(it, clipId, transition) }

    fun setTransitionAllCuts(clipId: String, transition: Transition?) = edit { Edits.setTransitionAllCuts(it, clipId, transition) }

    fun setClipEffect(clipId: String, kind: EffectKind, intensity: Float?) =
        edit { Edits.setEffect(it, clipId, kind, intensity) }

    // ---- Effect stack and presets (P2-14) ----------------------------------------------------------------

    fun addClipEffect(clipId: String, kind: EffectKind) = edit { Edits.addEffect(it, clipId, kind) }

    internal val shaderPacks = ShaderPackController(app, viewModelScope, ::toast)

    fun addCommunityEffect(clipId: String, pack: dev.itedit.core.project.ShaderPack) =
        edit { Edits.addCustomEffect(it, clipId, pack.id, pack.params.map { p -> p.defaultNorm }) }

    fun updateClipEffect(
        clipId: String, index: Int, intensity: Float? = null, enabled: Boolean? = null,
        speed: Float? = null, size: Float? = null, angle: Float? = null, color: Int? = null, args: List<Float>? = null,
    ) = edit { Edits.updateEffect(it, clipId, index, intensity, enabled, speed, size, angle, color, args) }

    fun removeClipEffect(clipId: String, index: Int) = edit { Edits.removeEffect(it, clipId, index) }

    fun moveClipEffect(clipId: String, from: Int, to: Int) = edit { Edits.moveEffect(it, clipId, from, to) }

    private val presetStore = PresetStore(app)
    private val _presets = MutableStateFlow<List<ClipPreset>>(emptyList())
    val presets: StateFlow<List<ClipPreset>> = _presets.asStateFlow()

    fun loadPresets() {
        viewModelScope.launch { _presets.value = withContext(Dispatchers.IO) { presetStore.list() } }
    }

    private fun presetIo(done: String?, work: () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
                done?.let(::toast)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Preset failed")
            }
            _presets.value = withContext(Dispatchers.IO) { presetStore.list() }
        }
    }

    fun savePreset(clip: Clip, name: String) {
        val preset = Presets.capture(name, clip)
        presetIo("Saved preset \"${preset.name}\" (${preset.summary})") { presetStore.save(preset) }
    }

    fun addPopularLook(preset: ClipPreset) = presetIo("Added \"${preset.name}\" to Popular templates") { presetStore.save(preset) }

    fun deletePreset(name: String) = presetIo(null) { presetStore.delete(name) }

    fun importPreset(uri: Uri) = presetIo("Preset imported") { presetStore.import(uri) }

    fun exportPreset(preset: ClipPreset, uri: Uri) = presetIo("Preset exported") { presetStore.export(preset, uri) }

    fun saveTitlePreset(style: TitleStyle, name: String) {
        val preset = Presets.captureTitle(name, style)
        presetIo("Saved title style \"${preset.name}\"") { presetStore.save(preset) }
    }

    fun saveCaptionPreset(style: SubtitleStyle, name: String) {
        val preset = Presets.captureCaption(name, style)
        presetIo("Saved caption style \"${preset.name}\"") { presetStore.save(preset) }
    }

    /** Puts a saved title look on [clipId], keeping its words (P2-20). */
    fun applyTitlePreset(clipId: String, preset: ClipPreset) {
        val doc = currentDoc() ?: return
        val clip = runCatching { doc.timeline.findClip(clipId).second }.getOrNull() ?: return
        setTitle(clipId, Presets.titleStyle(Titles.style(doc, clip), preset))
    }

    /** Applies [preset] to [clipId], or to every clip on its track when [wholeTrack]. One undo step. */
    fun applyPreset(clipId: String, preset: ClipPreset, wholeTrack: Boolean) = edit { t ->
        val ids = if (wholeTrack) t.findClip(clipId).first.clips.map { it.id } else listOf(clipId)
        Presets.apply(t, ids, preset)
    }

    fun setClipColor(clipId: String, color: ColorAdjust) = edit { Edits.setColor(it, clipId, color) }

    /** Copies a picked `.cube` into the app and applies it to the clip at full strength. */
    fun importLut(clipId: String, uri: Uri) {
        viewModelScope.launch {
            val id = try {
                withContext(Dispatchers.IO) { luts.import(uri) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Couldn't import LUT: ${e.message}")
                return@launch
            }
            edit { t ->
                val clip = t.findClip(clipId).second
                Edits.setColor(t, clipId, clip.color.copy(lut = id, lutIntensity = 1f))
            }
        }
    }

    /** Matches [clip]'s frame at the playhead to a frame of [refClipId] (histogram match baked into a LUT), one undo step. */
    fun matchColor(clip: Clip, refClipId: String, playheadUs: Long) {
        val playable = _state.value.playable ?: return
        val ref = playable.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == refClipId } ?: return
        val srcMedia = playable.mediaById(clip.mediaId) ?: return
        val refMedia = playable.mediaById(ref.mediaId) ?: return
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    fun grab(m: MediaRef, us: Long): IntArray {
                        val b = dev.itedit.core.media.FrameGrabber.still(getApplication(), m, Uri.parse(m.bundledPath ?: m.originalUri), us, 256)
                            ?: throw IllegalStateException("Could not read a frame")
                        try {
                            return IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                        } finally {
                            b.recycle()
                        }
                    }
                    val curves = dev.itedit.core.project.ColorMatch.curves(
                        dev.itedit.core.project.ColorMatch.histograms(grab(srcMedia, clip.sourceAt(playheadUs))),
                        dev.itedit.core.project.ColorMatch.histograms(grab(refMedia, ref.sourceAt((ref.startUs + ref.endUs) / 2))),
                    )
                    luts.save("Match ${refMedia.displayName}", dev.itedit.core.project.ColorMatch.toCube(curves, title = "Match ${refMedia.displayName}"))
                }
                edit { t -> Edits.setColor(t, clip.id, t.findClip(clip.id).second.color.copy(lut = id, lutIntensity = 1f)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Colour match failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun splitAtPlayhead() {
        val id = _state.value.selectedClipId ?: return
        edit { Links.split(it, id, _state.value.playheadUs, ::newId, ::newId) }
    }

    fun duplicateSelected() {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.duplicate(it, id, UUID.randomUUID().toString()) }
    }

    /** Slip: moves the footage inside the selected clip by [frames] without moving or resizing the clip. */
    fun slipSelected(frames: Int) {
        val id = _state.value.selectedClipId ?: return
        val media = currentDoc()?.media.orEmpty().associateBy { it.id }
        edit { Edits.slip(it, id, frames) { mediaId -> media[mediaId]?.durationUs?.takeIf { d -> d > 0 } ?: Long.MAX_VALUE } }
    }

    fun nudgeSelected(frames: Int) {
        val id = _state.value.selectedClipId ?: return
        // Main-track slides may lengthen the clip before; it can't run past the end of its media.
        val media = currentDoc()?.media.orEmpty().associateBy { it.id }
        val available = { mediaId: String ->
            media[mediaId]?.takeIf { it.kind != MediaKind.IMAGE && it.durationUs > 0 }?.durationUs ?: Long.MAX_VALUE
        }
        edit { Edits.nudge(it, id, frames, available) }
    }

    // ---- Quick actions (P3-06b) ---------------------------------------------------------------------------

    /** One-tap keyframe for position, scale, rotation and opacity at the playhead (add all, or remove all). */
    fun quickKeyframe() {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.toggleTransformKeyframes(it, id, _state.value.playheadUs) }
    }

    /** Delete the part of the selected clip left ([keepRight]) or right of the playhead. */
    fun trimSelectedToPlayhead(keepRight: Boolean) {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.trimToPlayhead(it, id, _state.value.playheadUs, keepRight) }
    }

    /** Moves the selected clip to the nearest free lane of its kind above or below. */
    fun moveSelectedLane(up: Boolean) {
        val id = _state.value.selectedClipId ?: return
        edit { t ->
            val lane = Edits.neighbourLane(t, id, up) ?: throw EditException("No free ${if (up) "lane above" else "lane below"}; add a lane first")
            Edits.move(t, id, t.findClip(id).second.startUs, lane)
        }
    }

    /** Layer order: puts the selected clip's lane above ([toFront]) or beneath the other lanes of its kind. */
    fun bringSelectedLane(toFront: Boolean) {
        val id = _state.value.selectedClipId ?: return
        edit { t -> Edits.bringLane(t, t.findClip(id).first.id, toFront) }
    }

    fun toggleSelectedLock() {
        val id = _state.value.selectedClipId ?: return
        edit { t -> t.findClip(id).first.let { Edits.setTrackLocked(t, it.id, !it.locked) } }
    }

    /** What "Copy style" took: a title's look, or a clip's look and effects as a preset. */
    private val _copiedStyle = MutableStateFlow<Any?>(null)
    val copiedStyle: StateFlow<Any?> = _copiedStyle.asStateFlow()

    fun copySelectedStyle() {
        val doc = currentDoc() ?: return
        val clip = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == _state.value.selectedClipId } ?: return
        _copiedStyle.value = if (Titles.isTitle(clip)) Titles.style(doc, clip) else Presets.capture("Copied style", clip)
        toast("Style copied. Select another clip and tap Paste style")
    }

    fun pasteStyleToSelected() {
        val doc = currentDoc() ?: return
        val clip = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == _state.value.selectedClipId } ?: return
        when (val copied = _copiedStyle.value) {
            is TitleStyle -> if (Titles.isTitle(clip)) setTitle(clip.id, Titles.style(doc, clip).withLook(copied).copy(
                animIn = copied.animIn, animOut = copied.animOut, animDurationUs = copied.animDurationUs,
            )) else toast("That style is for text; select a text clip")
            is ClipPreset -> if (!Titles.isTitle(clip)) applyPreset(clip.id, copied, wholeTrack = false) else toast("That style is for video; select a video or photo")
            else -> toast("Copy a style first")
        }
    }

    /** Swaps the selected clip's file for [uri], keeping its place, length, look and effects. */
    fun replaceSelected(uri: Uri) = launchBusy {
        val id = _state.value.selectedClipId ?: return@launchBusy
        val batch = importer.import(listOf(uri))
        val media = batch.media.firstOrNull() ?: run { toast(batch.errors.firstOrNull() ?: "Couldn't open that file"); return@launchBusy }
        val doc = currentDoc() ?: return@launchBusy
        val old = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == id }?.let { doc.mediaById(it.mediaId) }
        if (old != null && (old.kind == MediaKind.AUDIO) != (media.kind == MediaKind.AUDIO)) {
            toast(if (old.kind == MediaKind.AUDIO) "Pick an audio file" else "Pick a video or photo")
            return@launchBusy
        }
        val available = if (media.kind == MediaKind.IMAGE || media.durationUs <= 0) Long.MAX_VALUE else media.durationUs
        try {
            commit(doc.copy(media = doc.media + media, timeline = Edits.replaceSource(doc.timeline, id, media.id, available)))
        } catch (e: EditException) {
            toast(e.message ?: "Couldn't replace")
            return@launchBusy
        }
        copyTemporary(batch)
    }

    /** Save immediately (app going to background). */
    fun saveNow() = flushSave()

    // ---- Export ----------------------------------------------------------------------------------------------

    fun setExportSettings(settings: ExportSettings) {
        val newShape = settings.aspect != _state.value.exportSettings.aspect
        _state.update { it.copy(exportSettings = settings) }
        // The preview frame follows the chosen shape (9:16, 1:1, 16:9...) so it matches the export.
        preview.outputAspect = settings.frameAspect
        // A new ratio is an undo step of its own; Undo brings the old ratio back and leaves the clips alone.
        if (newShape) docEdit { FrameShape.set(it, settings.aspect) }
    }

    /** Render the current document into [destination] (a SAF document the user just created). */
    fun export(destination: Uri, laneId: String? = null) {
        val whole = currentDoc() ?: return
        // One lane on its own (separate export per lane); audio lanes can only make sound files.
        val doc = laneId?.let { LaneExport.only(whole, it) } ?: whole
        flushSave()
        preview.pause()
        ExportManager.start(
            getApplication(),
            run {
                val settings = _state.value.exportSettings.let {
                    if (laneId != null && it.format.video && doc.timeline.tracks.firstOrNull()?.kind == TrackKind.AUDIO) it.copy(format = ExportFormat.M4A) else it
                }
                val track = Captions.primaryTrack(doc).takeIf { settings.burnCaptions }
                ExportManager.Request(
                    planFor(doc), settings, destination, doc.name,
                    captions = track?.let { CaptionWords.cues(doc, it.id) }.orEmpty(),
                    captionStyle = track?.let { Captions.style(doc, it.id) } ?: SubtitleStyle(),
                    cover = exportCover(doc),
                )
            },
        )
    }

    fun cancelExport() = ExportManager.cancel(getApplication())

    // ---- Fonts -----------------------------------------------------------------------------------------------

    fun setAssetsFolder(tree: Uri) {
        fonts.setAssetsFolder(tree)
        refreshFonts()
    }

    fun refreshFonts() {
        if (_state.value.fontsRefreshing) return
        _state.update { it.copy(fontsRefreshing = true) }
        viewModelScope.launch {
            try {
                fonts.refresh()
            } catch (e: Exception) {
                toast("Could not read the fonts folder: ${e.message}")
            } finally {
                _state.update { it.copy(fontsRefreshing = false) }
            }
        }
    }

    /** Copies picked font files into the font library and confirms what was saved. */
    fun importFonts(uris: List<Uri>) {
        if (uris.isEmpty()) return
        fontJob(IMPORTING) { fonts.importFiles(uris) }
    }

    /** Imports every font (and .zip pack) found in a picked folder and its subfolders. */
    fun importFontFolder(tree: Uri) = fontJob(IMPORTING) { fonts.importTree(tree) }

    fun downloadGoogleFont(family: GoogleFamily) {
        if (family.family in _state.value.fontsBusy) return
        fontJob(family.family) { fonts.downloadGoogle(family) }
    }

    fun downloadOpenFont(font: OpenFont) {
        if (font.family in _state.value.fontsBusy) return
        fontJob(font.family) { fonts.downloadOpen(font) }
    }

    fun downloadWebFont(font: WebFont) {
        if (font.url in _state.value.fontsBusy) return
        fontJob(font.url) { fonts.downloadWeb(font) }
    }

    private fun fontJob(busyKey: String, work: suspend () -> FontAddResult) {
        _state.update { it.copy(fontsBusy = it.fontsBusy + busyKey) }
        viewModelScope.launch {
            val result = try {
                work()
            } finally {
                _state.update { it.copy(fontsBusy = it.fontsBusy - busyKey) }
            }
            _state.update { it.copy(fontNotice = FontNotice.of(result)) }
            // A first font saved with nothing chosen yet becomes the caption font, so it shows up right away.
            if (currentFontKey() == null) result.saved.firstOrNull()?.let { pickFont(it.key) }
        }
    }

    /** Removes a library font; captions that used it go back to the default font (undoable). */
    fun removeFont(key: String) {
        viewModelScope.launch {
            fonts.remove(key)
            if (_state.value.fontKey == key) _state.update { it.copy(fontKey = null) }
            val doc = currentDoc() ?: return@launch
            val track = Captions.primaryTrack(doc) ?: return@launch
            val style = Captions.style(doc, track.id)
            if (style.fontKey == key) commit(Captions.setStyle(doc, track.id, style.copy(fontKey = null)))
        }
    }

    /** The caption font in use: picked this session, else the open project's caption style. */
    private fun currentFontKey(): String? = _state.value.fontKey ?: currentDoc()?.let { doc ->
        Captions.primaryTrack(doc)?.let { Captions.style(doc, it.id).fontKey }
    }

    fun loadFontCatalog(force: Boolean = false) {
        if (_state.value.catalogLoading || (!force && fonts.catalog.value.isNotEmpty())) return
        _state.update { it.copy(catalogLoading = true, catalogError = null) }
        viewModelScope.launch {
            try {
                fonts.loadCatalog(force)
            } catch (e: Exception) {
                _state.update { it.copy(catalogError = "Could not load Google Fonts (${e.message ?: "no connection"}). Check the internet connection and try again.") }
            } finally {
                _state.update { it.copy(catalogLoading = false) }
            }
        }
    }

    fun dismissFontNotice() = _state.update { it.copy(fontNotice = null) }

    /** Remembers the font and applies it to the captions' style, so picking a font restyles captions live. */
    fun pickFont(key: String) {
        _state.update { it.copy(fontKey = key) }
        val doc = currentDoc() ?: return
        val track = Captions.primaryTrack(doc) ?: return
        commit(Captions.setStyle(doc, track.id, Captions.style(doc, track.id).copy(fontKey = key)))
    }

    // ---- Captions --------------------------------------------------------------------------------------------

    fun addCaptionAtPlayhead(trackId: String? = null) = docEdit { doc ->
        val next = Captions.add(doc, _state.value.playheadUs, DEFAULT_CAPTION_US, "", ::newId, trackId)
        val before = doc.timeline.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.id } }
        val added = next.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id !in before }
        _state.update { it.copy(selectedClipId = added?.id) }
        next
    }

    /** Adds a text title at the playhead and selects it (P2-09). */
    fun addTitle(style: TitleStyle = TitleStyle(text = "", hint = "Title"), trackId: String? = null) = docEdit { doc ->
        val (next, clipId) = Titles.add(doc, _state.value.playheadUs, style, ::newId, trackId)
        _state.update { it.copy(selectedClipId = clipId) }
        next
    }

    /**
     * Adds an audio visualizer at the playhead (a title layer that draws the spectrum of the sound there): the audio
     * clip or video under the playhead, else the first one on the timeline. Its length follows that clip.
     */
    fun addVisualizer() = docEdit { doc ->
        val at = _state.value.playheadUs
        val clips = doc.timeline.tracks.filter { !it.muted }.flatMap { it.clips }.filter { c ->
            doc.mediaById(c.mediaId)?.let { it.kind == MediaKind.AUDIO || (it.kind == MediaKind.VIDEO && it.audioSampleRate > 0) } == true
        }
        val clip = clips.firstOrNull { at in it } ?: clips.minByOrNull { it.startUs } ?: throw EditException("Add a video or audio clip first")
        val media = doc.mediaById(clip.mediaId)!!
        val start = if (at in clip) at else clip.startUs
        val viz = VizStyle(
            sourceKey = "${media.id}-${media.sizeBytes}", sourceUri = media.bundledPath ?: media.originalUri,
            offsetUs = clip.sourceAt(start),
        )
        val style = TitleStyle(
            text = "", sizeFraction = 0.18f, color = 0xFF4DD2FF.toInt(), gradientColor = 0xFFFF4FA3.toInt(), shadow = false,
            animIn = TitleAnim.FADE, animOut = TitleAnim.FADE, viz = viz,
        )
        val (next, clipId) = Titles.add(doc, start, style, ::newId, durationUs = (clip.endUs - start).coerceAtLeast(Titles.DEFAULT_DURATION_US))
        _state.update { it.copy(selectedClipId = clipId) }
        SpectrumStore.prepare(getApplication<Application>(), viz.sourceKey, viz.sourceUri)
        next
    }

    /** Adds a gold dust particle layer at the playhead, the whole frame, 8 s long; change the kind and colour in its panel. */
    fun addParticles() = docEdit { doc ->
        val (name, particles, color) = Particles.PRESETS.first()
        val style = TitleStyle(text = "", color = color, shadow = false, animIn = TitleAnim.FADE, animOut = TitleAnim.FADE, animDurationUs = 800_000, particles = particles)
        val (next, clipId) = Titles.add(doc, _state.value.playheadUs, style, ::newId, durationUs = 8_000_000)
        _state.update { it.copy(selectedClipId = clipId, message = "Added $name: pick snow, fireflies or embers in its panel") }
        next
    }

    fun setTitle(clipId: String, style: TitleStyle) = docEdit { Branding.restyle(it, clipId, style, frameAspect(), ::newId) }

    // ---- Text and watermark removal (P3-08b) ------------------------------------------------------------------

    fun setErase(clipId: String, erase: Erase?) = edit { Edits.setErase(it, clipId, erase) }

    /** Logos and burned-in text found in [clip] (see `Erasing.detectStatic`); empty when nothing stands out. */
    suspend fun detectEraseAreas(clip: Clip, media: MediaRef): List<EraseArea> = withContext(Dispatchers.Default) {
        val (frames, w, h) = withContext(Dispatchers.IO) { eraseSamples(getApplication(), clip, media) }
        if (frames.isEmpty() || w < 8 || h < 8) emptyList() else Erasing.detectStatic(frames, w, h)
    }

    // ---- Face retouch (N-44) ---------------------------------------------------------------------------------

    private val _retouchBusy = MutableStateFlow(false)
    val retouchBusy: StateFlow<Boolean> = _retouchBusy.asStateFlow()

    fun setRetouch(clipId: String, retouch: dev.itedit.core.timeline.Retouch?) = edit { Edits.setRetouch(it, clipId, retouch) }

    /** Finds the face on the still at [sourceUs] on the device, then starts a retouch there (a redo keeps the sliders). */
    fun findFace(clip: Clip, media: MediaRef, sourceUs: Long) {
        if (_retouchBusy.value) return
        _retouchBusy.value = true
        viewModelScope.launch {
            try {
                val marks = withContext(Dispatchers.Default) {
                    val still = dev.itedit.core.media.FrameGrabber.still(getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 720)
                        ?: throw IllegalStateException("Could not read the picture")
                    try {
                        dev.itedit.core.media.FaceFinder.open(getApplication()).use { it.find(still) }
                    } finally {
                        still.recycle()
                    }
                }
                if (marks == null) toast("No face found on this frame. Move the playhead to a clear, upright face.")
                else setRetouch(clip.id, clip.retouch?.copy(face = marks) ?: dev.itedit.core.timeline.Retouch(marks, slim = 0.3f, eyes = 0.2f, teeth = 0.3f))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Face search failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _retouchBusy.value = false
            }
        }
    }

    // ---- AI cutout (N-09) ------------------------------------------------------------------------------------

    /** Percent done while the subject is being found, or null. */
    private val _cutoutBusy = MutableStateFlow<Int?>(null)
    val cutoutBusy: StateFlow<Int?> = _cutoutBusy.asStateFlow()

    fun setCutout(clipId: String, cutout: dev.itedit.core.timeline.Cutout?) = edit { Edits.setCutout(it, clipId, cutout) }

    // ---- Cinematic focus ---------------------------------------------------------------------------------

    /** Percent done while the depth is being analysed, or null. */
    private val _focusBusy = MutableStateFlow<Int?>(null)
    val focusBusy: StateFlow<Int?> = _focusBusy.asStateFlow()

    fun setFocus(clipId: String, focus: dev.itedit.core.timeline.Focus?) = edit { Edits.setFocus(it, clipId, focus) }

    /** Runs the depth model over the clip's source range and sets focus at nearness [depth] (keeping the old settings on a redo). */
    fun buildFocus(clip: Clip, media: MediaRef, depth: Float) {
        if (_focusBusy.value != null) return
        _focusBusy.value = 0
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    dev.itedit.core.media.FocusDepths.build(
                        getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri), clip.sourceStartUs, clip.sourceEndUs,
                    ) { _focusBusy.value = it }
                }
                setFocus(clip.id, (clip.focus ?: dev.itedit.core.timeline.Focus(id, depth = depth)).copy(depthId = id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Focus analysis failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _focusBusy.value = null
            }
        }
    }

    /** Smart cutout: finds the object in [prompt] (box or tap) at source time [pickUs] and follows it through the clip. */
    fun pickCutout(clip: Clip, media: MediaRef, pickUs: Long, prompt: dev.itedit.core.project.ObjectSelect.Prompt, sensitivity: Float = 0.5f, edgeTam: Boolean = false) {
        if (_cutoutBusy.value != null) return
        _cutoutBusy.value = 0
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    CutoutMattes.buildPicked(
                        getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri),
                        clip.sourceStartUs, clip.sourceEndUs, pickUs, prompt, sensitivity, edgeTam = edgeTam,
                    ) { _cutoutBusy.value = it }
                }
                setCutout(clip.id, (clip.cutout ?: dev.itedit.core.timeline.Cutout(id)).copy(matteId = id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Select failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _cutoutBusy.value = null
            }
        }
    }

    /** Object erase: EdgeTAM finds the object in [prompt] at source time [pickUs] and follows it through [clip]; [done] gets the matte id. */
    fun eraseObject(clip: Clip, media: MediaRef, pickUs: Long, prompt: dev.itedit.core.project.ObjectSelect.Prompt, done: (String) -> Unit) {
        if (_cutoutBusy.value != null) return
        _cutoutBusy.value = 0
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    CutoutMattes.buildPicked(
                        getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri),
                        clip.sourceStartUs, clip.sourceEndUs, pickUs, prompt, edgeTam = true,
                    ) { _cutoutBusy.value = it }
                }
                done(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Object erase failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _cutoutBusy.value = null
            }
        }
    }

    /**
     * Text behind a picture element: finds the object in [prompt] on [base] at source time [pickUs], follows it through the
     * clip, and hands back the [BehindSubject] for the title or caption style to carry.
     */
    fun pickBehind(base: Clip, media: MediaRef, pickUs: Long, prompt: dev.itedit.core.project.ObjectSelect.Prompt, sensitivity: Float, done: (dev.itedit.core.project.BehindSubject) -> Unit) {
        if (_cutoutBusy.value != null) return
        _cutoutBusy.value = 0
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    CutoutMattes.buildPicked(
                        getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri),
                        base.sourceStartUs, base.sourceEndUs, pickUs, prompt, sensitivity,
                    ) { _cutoutBusy.value = it }
                }
                done(dev.itedit.core.project.BehindSubject(id, base.startUs, base.sourceStartUs, base.speed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Select failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _cutoutBusy.value = null
            }
        }
    }

    /** Aims the cutout's colour match at the picture [base] shows at [baseUs] (the shot the subject is dropped into). */
    fun matchCutoutColors(clip: Clip, media: MediaRef, layerUs: Long, base: MediaRef, baseUs: Long) {
        val cutout = clip.cutout ?: return
        viewModelScope.launch {
            val matched = withContext(Dispatchers.Default) {
                runCatching {
                    dev.itedit.core.media.CutoutBlend.matchTo(
                        getApplication(), cutout, media, Uri.parse(media.bundledPath ?: media.originalUri), layerUs,
                        base, Uri.parse(base.bundledPath ?: base.originalUri), baseUs,
                    )
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            }
            if (matched != null) setCutout(clip.id, matched) else toast("Could not read the video below")
        }
    }

    /** Segments the clip's source range on the device, then sets the cutout (keeping the old edge settings on a redo). */
    fun buildCutout(clip: Clip, media: MediaRef, soft: Boolean = false) {
        if (_cutoutBusy.value != null) return
        _cutoutBusy.value = 0
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    CutoutMattes.build(getApplication(), media, Uri.parse(media.bundledPath ?: media.originalUri), clip.sourceStartUs, clip.sourceEndUs,
                        open = { if (soft) SelfieSegmenter.openSoft(getApplication()) else SelfieSegmenter.open(getApplication()) },
                    ) { _cutoutBusy.value = it }
                }
                setCutout(clip.id, (clip.cutout ?: dev.itedit.core.timeline.Cutout(id)).copy(matteId = id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Cutout failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _cutoutBusy.value = null
            }
        }
    }

    fun say(text: String) = toast(text)

    // ---- Elements and text templates (P3-06e) ----------------------------------------------------------------

    internal val elements = ElementLibrary(app)

    /** Adds a catalog sticker at the playhead, downloading it first (once; offline after that). */
    fun addSticker(item: ElementCatalog.Item) {
        val catalog = elements.catalog.value ?: return
        viewModelScope.launch {
            if (elements.ensure(item.key)) addTitle(catalog.stickerStyle(item))
            else toast("Couldn't download ${item.n}. Check the connection and try again.")
        }
    }

    /** Adds a user's own animated GIF as a sticker layer at the playhead. */
    fun addGifSticker(uri: Uri) {
        viewModelScope.launch {
            val item = elements.importGif(uri)
            val catalog = elements.catalog.value ?: run { elements.load(); elements.catalog.value }
            if (catalog == null) toast("Elements aren't loaded yet. Open the Elements sheet once and try again.")
            else if (item == null) toast("That file isn't a readable GIF.") else addTitle(catalog.stickerStyle(item))
        }
    }

    /** Adds a text template, first fetching its Google font into the font library if it isn't there yet. */
    fun addTemplate(t: ElementCatalog.Template) {
        viewModelScope.launch {
            val family = t.font
            var key = family?.let { f -> fonts.fonts.value.firstOrNull { it.family.equals(f, ignoreCase = true) }?.key }
            if (family != null && key == null) {
                val result = fonts.downloadGoogle(ElementLibrary.googleFamily(t))
                key = result.saved.firstOrNull()?.key
                if (key != null) fonts.refresh() else toast("Couldn't download the $family font; using the default until you're online.")
            }
            addTitle(t.style.copy(fontKey = key))
        }
    }

    // ---- Brand kit (P3-08a) ----------------------------------------------------------------------------------

    internal val brand = BrandStore(app)
    private val _brandKit = MutableStateFlow(BrandKit())
    val brandKit: StateFlow<BrandKit> = _brandKit.asStateFlow()
    /** Main colors of the logo imported last, offered as one-tap brand colors. */
    private val _logoColors = MutableStateFlow<List<Int>>(emptyList())
    val logoColors: StateFlow<List<Int>> = _logoColors.asStateFlow()

    private fun frameAspect(): Float = _state.value.exportSettings.frameAspect

    fun loadBrandKit() {
        viewModelScope.launch {
            val kit = withContext(Dispatchers.IO) { brand.kit() }
            _brandKit.value = kit
            BrandColors.colors.value = kit.colors
        }
    }

    fun setBrandKit(kit: BrandKit) {
        _brandKit.value = kit
        BrandColors.colors.value = kit.colors
        viewModelScope.launch(Dispatchers.IO) { brand.save(kit) }
    }

    /** Keeps a picked video/image as the kit's credit (branding) clip. */
    fun importCredit(uri: Uri) {
        viewModelScope.launch {
            try {
                val credit = withContext(Dispatchers.IO) { brand.importCredit(uri) }
                setBrandKit(_brandKit.value.copy(credit = credit))
            } catch (e: Exception) {
                toast("Couldn't add the credit video: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Adds the kit's credit video or image as an intro (start) or outro (end) on the main track. */
    fun addCredit(intro: Boolean) = launchBusy {
        val credit = _brandKit.value.credit ?: return@launchBusy
        val file = brand.creditFile(credit) ?: return@launchBusy toast("The credit file is gone; import it again")
        val batch = importer.import(listOf(Uri.fromFile(file))) { }
        val ref = batch.media.firstOrNull() ?: return@launchBusy toast(batch.errors.firstOrNull() ?: "Couldn't read the credit file")
        val doc = currentDoc() ?: return@launchBusy
        val result = try {
            Branding.addCredit(doc, ref, intro, ::newId)
        } catch (e: EditException) {
            return@launchBusy toast("Couldn't add the credit: ${e.message}")
        } ?: return@launchBusy toast("The credit has no length or the main track is locked")
        commit(result.first)
        select(result.second)
    }

    fun importLogo(uri: Uri) {
        viewModelScope.launch {
            try {
                val (logo, colors) = withContext(Dispatchers.IO) { brand.importLogo(uri) }
                setBrandKit(_brandKit.value.copy(logos = _brandKit.value.logos + logo))
                _logoColors.value = colors.filter { it !in _brandKit.value.colors }
            } catch (e: Exception) {
                toast("Couldn't add the logo: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Makes a logo from typed [text] and saves it in the kit. */
    fun createTextLogo(text: String, color: Int, bold: Boolean) {
        if (text.isBlank()) return
        viewModelScope.launch {
            try {
                val (logo, _) = withContext(Dispatchers.IO) { brand.createTextLogo(text.trim(), color, bold) }
                setBrandKit(_brandKit.value.copy(logos = _brandKit.value.logos + logo))
            } catch (e: Exception) {
                toast("Couldn't make the logo: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Adds [logo] at the playhead, or over the whole video, and selects it. */
    fun addLogo(logo: BrandLogo, wholeVideo: Boolean) = docEdit { doc ->
        val (next, clipId) = Branding.addLogo(doc, logo, _state.value.playheadUs, frameAspect(), wholeVideo, ::newId)
        _state.update { it.copy(selectedClipId = clipId) }
        next
    }

    /** Adds a brand-kit frame or line at the playhead, or over the whole video, and selects it. */
    fun addFrame(frame: BrandFrame, wholeVideo: Boolean) = docEdit { doc ->
        val (next, clipId) = Branding.addFrame(doc, frame, _state.value.playheadUs, wholeVideo, ::newId)
        _state.update { it.copy(selectedClipId = clipId) }
        next
    }

    /** Saves this logo layer's look as its brand-kit default. */
    fun saveLogoLook(style: TitleStyle) {
        val key = style.logo ?: return
        val kit = _brandKit.value
        if (kit.logos.none { it.key == key }) return toast("This logo is no longer in the brand kit")
        setBrandKit(kit.copy(logos = kit.logos.map { if (it.key == key) it.copy(style = style) else it }))
        toast("Saved as this logo's default look")
    }

    fun setCaptionText(clipId: String, text: String) = docEdit { Captions.setText(it, clipId, text, ::newId) }

    /** One caption's own position/size/rotation (one undo step); null puts it back on the track style. */
    fun setCaptionPlacement(clipId: String, placement: dev.itedit.core.project.CaptionPlacement?) =
        docEdit { Captions.setPlacement(it, clipId, placement) }

    /** Gives every caption on this caption's track the same placement ("apply to all"). */
    fun applyCaptionPlacementToAll(clipId: String) = docEdit { Captions.applyPlacementToTrack(it, clipId) }

    fun setCaptionSpan(clipId: String, startUs: Long, endUs: Long) =
        docEdit { it.copy(timeline = Edits.setSpan(it.timeline, clipId, startUs, endUs)) }

    /** One undo step for a caption list / batch edit (CaptionBatch). Clears a selection the edit removed. */
    fun editCaptions(change: (ProjectDocument, () -> String) -> ProjectDocument) {
        docEdit { change(it, ::newId) }
        val sel = _state.value.selectedClipId ?: return
        if (currentDoc()?.timeline?.tracks?.none { t -> t.clips.any { it.id == sel } } == true) select(null)
    }

    fun setSubtitleStyle(style: SubtitleStyle) = docEdit { doc ->
        val track = Captions.primaryTrack(doc) ?: throw EditException("No subtitle track")
        Captions.setStyle(doc, track.id, style)
    }

    /** Writes the primary subtitle track as `.srt`, `.vtt`, `.sbv`, `.ass` or `.txt` into a document the user created. */
    fun exportSubtitles(destination: Uri, extension: String) = launchBusy {
        val doc = currentDoc() ?: return@launchBusy
        val track = Captions.primaryTrack(doc) ?: return@launchBusy
        val cues = Captions.cues(doc, track.id)
        val text = SubtitleFormats.serialize(extension, cues)
        withContext(Dispatchers.IO) {
            val out = getApplication<Application>().contentResolver.openOutputStream(destination, "wt")
                ?: error("Could not open the file for writing")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }
        toast("Saved ${cues.size} captions")
    }

    private fun docEdit(change: (ProjectDocument) -> ProjectDocument) {
        val doc = currentDoc() ?: return
        try {
            commit(change(doc))
        } catch (e: EditException) {
            toast(e.message ?: "Edit not possible")
        }
    }

    private fun newId(): String = UUID.randomUUID().toString()

    // ---- Missing media ---------------------------------------------------------------------------------------

    private fun planFor(doc: ProjectDocument): RenderPlan {
        val s = _state.value
        return RenderPlan.from(Relink.playable(doc, s.mediaUris, s.missingMedia.mapTo(HashSet()) { it.id }))
    }

    /** Re-checks every media item; on open, offers the relink sheet when something is missing. */
    private fun locateMedia(offerRelink: Boolean = false) {
        val uri = _state.value.bundleUri
        val doc = currentDoc() ?: return
        locateJob?.cancel()
        locateJob = viewModelScope.launch {
            val found = locator.locate(uri, doc)
            if (currentDoc()?.media != doc.media) return@launch // media changed meanwhile; a newer check runs
            _state.update {
                it.copy(
                    mediaUris = found.uris,
                    missingMedia = found.missing,
                    showRelink = if (offerRelink) found.missing.isNotEmpty() else it.showRelink && found.missing.isNotEmpty(),
                )
            }
            currentDoc()?.let { preview.setPlan(planFor(it)) }
            requestProxies()
        }
    }

    /** Heavy sources (4K, high frame rate) get light preview copies in the background (P2-06). */
    private fun requestProxies() {
        _state.value.playable?.let { ProxyManager.request(getApplication(), it.media) }
    }

    fun showRelink(show: Boolean) = _state.update { it.copy(showRelink = show) }

    /** Scan a folder the user picked and relink every missing item that has a confident match. */
    fun relinkFromFolder(tree: Uri) = launchBusy {
        val missing = _state.value.missingMedia
        val links = Relink.bestMatches(missing, locator.scan(tree))
        val doc = currentDoc() ?: return@launchBusy
        if (links.isEmpty()) {
            toast("No matching files in that folder (same size, or same name and duration)")
            return@launchBusy
        }
        applyLinks(doc, links.mapValues { it.value.uri })
        toast("Relinked ${links.size} of ${missing.size}")
    }

    /** The user pointed at a file for one missing item. */
    fun relinkOne(mediaId: String, file: Uri) {
        runCatching {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(file, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val doc = currentDoc() ?: return
        applyLinks(doc, mapOf(mediaId to file.toString()))
    }

    /** Mark the new links playable before committing, so the preview rebuilds with them straight away. */
    private fun applyLinks(doc: ProjectDocument, links: Map<String, String>) {
        _state.update { s ->
            s.copy(mediaUris = s.mediaUris + links, missingMedia = s.missingMedia.filter { it.id !in links })
        }
        commit(Relink.apply(doc, links))
        locateMedia()
    }

    /** Copy all sources into the project folder so it survives files being moved or deleted. */
    // ---- Offline auto captions (P3-01) ------------------------------------------------------------------------

    /**
     * A short piece of the first clip to caption (the selection, else the first clip with sound): up to 30 s of audio as
     * WAV plus up to two upright JPEG stills, for the "Find lyrics online" listening step. Null when nothing can be read.
     */
    suspend fun songSample(clipIds: Set<String>): Pair<ByteArray, List<ByteArray>>? {
        val doc = currentDoc() ?: return null
        val playable = _state.value.playable ?: return null
        val clip = doc.timeline.tracks.filter { it.kind in setOf(TrackKind.VIDEO, TrackKind.OVERLAY, TrackKind.AUDIO) }
            .flatMap { it.sortedClips }.firstOrNull { clipIds.isEmpty() || it.id in clipIds } ?: return null
        val media = playable.mediaById(clip.mediaId)?.takeIf { it.kind != MediaKind.IMAGE && it.bundledPath == null } ?: return null
        val app = getApplication<Application>()
        val uri = Uri.parse(media.originalUri)
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val from = clip.sourceStartUs
                val to = minOf(clip.sourceEndUs, from + 30_000_000L)
                val pcm = dev.itedit.core.whisper.AudioDecoder.mono16k(app, uri, from, to)
                val frames = listOf(from, from + (to - from) / 2).mapNotNull { at ->
                    FrameGrabber.still(app, media, uri, at, 768)?.let { bmp ->
                        java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it); bmp.recycle() }.toByteArray()
                    }
                }
                dev.itedit.core.ai.SpeechToText.wav(pcm) to frames
            }.getOrNull()
        }
    }

    /**
     * Transcribes every video and audio clip on unmuted lanes (main, video layers, audio), or only the
     * multi-selected [clipIds] when there are any. The model downloads first if it isn't installed yet.
     */
    fun startAutoCaptions(
        engine: SpeechEngine,
        model: WhisperModels.Model,
        language: String,
        translate: Boolean,
        keepFillers: Boolean = false,
        mixedLanguages: Boolean = false,
        speakers: Boolean = false,
        speakerCount: Int = 0,
        added: AddedEngine? = null,
        /** Multi-select: caption just these clips (any lane with sound) instead of the main track. */
        clipIds: Set<String> = emptySet(),
        formalArabic: Boolean = false,
        /** Script text to sync to the sound of one clip instead of using the words the engine heard. */
        script: String? = null,
        songMode: Boolean = false,
    ) {
        val doc = currentDoc() ?: return
        val playable = _state.value.playable ?: return
        // Nothing selected = every clip with sound on unmuted lanes; a selection is taken as asked, muted or not.
        val lanes = doc.timeline.tracks.filter { it.kind in setOf(TrackKind.VIDEO, TrackKind.OVERLAY, TrackKind.AUDIO) && (clipIds.isNotEmpty() || !it.muted) }
        val clips = lanes.flatMap { it.sortedClips }.filter { clipIds.isEmpty() || it.id in clipIds }
        val items = clips.mapNotNull { clip ->
            // Playable media carry a readable URI; anything still unresolved is skipped.
            val media = playable.mediaById(clip.mediaId)?.takeIf { it.kind != MediaKind.IMAGE && it.bundledPath == null }
                ?: return@mapNotNull null
            AutoCaptions.Item(clip.id, media.originalUri, clip.sourceStartUs, clip.sourceEndUs)
        }
        if (items.isEmpty()) {
            toast(if (clipIds.isEmpty()) "Add a video or voice clip first" else "Pick a video or voice clip to caption")
            return
        }
        if (script != null && items.size > 1) {
            toast("To sync a script, pick one clip: tap Select on the timeline first")
            return
        }
        flushSave()
        AutoCaptions.start(getApplication(), AutoCaptions.Request(doc.id, items, model, language, translate, engine, keepFillers, mixedLanguages, speakers, speakerCount, added, formalArabic = formalArabic, script = script, songMode = songMode))
    }

    fun cancelAutoCaptions() = AutoCaptions.cancel(getApplication())

    // ---- Auto-reframe (P3-03) ---------------------------------------------------------------------------------

    private val _reframe = MutableStateFlow<ReframeProgress?>(null)
    /** Progress text while auto-reframe looks for the subject, else null. */
    val reframeProgress: StateFlow<ReframeProgress?> = _reframe.asStateFlow()

    /** Auto-reframe step and its percent across all clips (null before the first frame is read). */
    data class ReframeProgress(val label: String, val percent: Int?)

    /** The object auto-reframe follows instead of faces: what was picked on the clip's picture at source time [pickUs]. */
    data class ReframeFollow(val pickUs: Long, val prompt: dev.itedit.core.project.ObjectSelect.Prompt)
    private var reframeJob: Job? = null

    /**
     * Follows the subject in main-track videos ([onlyClipId], or all) for the [target] frame shape: sets the shape,
     * then writes a cover zoom and smooth position keyframes to each clip, in one undo step.
     */
    fun autoReframe(target: AspectRatio, onlyClipId: String?, smoothing: Reframe.Smoothing, follow: ReframeFollow? = null) {
        if (reframeJob?.isActive == true) return
        val doc = currentDoc() ?: return
        val playable = _state.value.playable ?: return
        val out = target.w.toFloat() / target.h
        val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO && !it.locked } ?: return toast("Unlock the main track first")
        val clips = main.sortedClips.filter { c ->
            (onlyClipId == null || c.id == onlyClipId) &&
                playable.mediaById(c.mediaId)?.let { it.kind == MediaKind.VIDEO && it.bundledPath == null } == true
        }
        if (clips.isEmpty()) return toast("Add a video clip to the main track first")
        reframeJob = viewModelScope.launch {
            _reframe.value = ReframeProgress("Starting", null)
            try {
                val plans = LinkedHashMap<String, ClipProps>()
                clips.forEachIndexed { i, c ->
                    val m = playable.mediaById(c.mediaId) ?: return@forEachIndexed
                    val aspect = ReframeAnalyzer.displayAspect(m) ?: return@forEachIndexed
                    val horizontal = Reframe.pansX(c.props.crop.aspect(aspect), out)
                    val samples = if (follow != null && onlyClipId != null) {
                        ReframeAnalyzer.analyzeObject(getApplication(), Uri.parse(m.originalUri), m, c.sourceStartUs, c.sourceEndUs, follow.pickUs, follow.prompt, horizontal) { p ->
                            _reframe.value = ReframeProgress("Following the object", p)
                        }
                    } else ReframeAnalyzer.analyze(getApplication(), Uri.parse(m.originalUri), m, c.sourceStartUs, c.sourceEndUs, horizontal) { p ->
                        _reframe.value = ReframeProgress("Finding the subject in clip ${i + 1} of ${clips.size}", (i * 100 + p) / clips.size)
                    }
                    Reframe.plan(c.props, aspect, out, samples, smoothing)?.let { plans[c.id] = it }
                }
                setExportSettings(_state.value.exportSettings.copy(aspect = target))
                if (plans.isNotEmpty()) edit { t -> plans.entries.fold(t) { acc, (id, p) -> Edits.replaceProps(acc, id, p) } }
                toast(if (plans.isEmpty()) "Already the right shape" else "Reframed ${plans.size} clips. Fine-tune them with position keyframes.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Auto-reframe failed")
            } finally {
                _reframe.value = null
            }
        }
    }

    fun cancelReframe() {
        reframeJob?.cancel()
    }

    private fun applyAutoCaptions(done: AutoCaptions.Status.Done) {
        val doc = currentDoc()
        if (doc == null || doc.id != done.docId) return // another project is open: keep the result for it
        AutoCaptions.clear()
        var withWords: ProjectDocument = doc
        val cues = done.segments.flatMap { (clipId, segments) ->
            val clip = doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == clipId } } ?: return@flatMap emptyList()
            // Word timings stay with the media so filler cuts can use them later.
            withWords = Fillers.record(withWords, clip, segments)
            Transcripts.cues(clip, segments, dropFillers = done.keptFillers)
        }
        if (cues.isEmpty()) {
            toast("No speech found")
            return
        }
        try {
            val (next, added) = Captions.import(withWords, cues, ::newId)
            commit(next)
            val heard = done.segments.values.flatten().mapNotNull { it.language }.distinct()
                .map { code -> AutoCaptions.LANGUAGES.firstOrNull { it.first == code }?.second ?: code.replaceFirstChar(Char::uppercase) }
            val languages = if (heard.isEmpty()) "" else " (${heard.joinToString()})"
            toast("Added $added captions$languages. Tap one to fix a word.")
        } catch (e: EditException) {
            toast(e.message ?: "Captions could not be added")
        }
    }

    // ---- Library backup to Google Drive ---------------------------------------------------------------------

    private var backupJob: Job? = null

    /** Starts an automatic backup [delayMs] after the latest call, when one is due (see [ProjectStore.backupDue]). */
    fun backUpIfDue(delayMs: Long = 0) {
        backupJob?.cancel()
        backupJob = viewModelScope.launch {
            delay(delayMs)
            if (!Backups.isRunning && store.backupDue) Backups.backUp(getApplication())
        }
    }

    val backupFile: Uri? get() = store.backupFile
    fun backupFileName(file: Uri) = store.backupFileName(file)
    val lastBackupAtMs: Long get() = store.lastBackupAtMs

    fun setBackupFile(file: Uri) {
        store.setBackupFile(file)
        Backups.backUp(getApplication())
    }

    var autoBackup: Boolean
        get() = store.autoBackup
        set(value) { store.autoBackup = value }

    var backupAllMedia: Boolean
        get() = store.backupAllMedia
        set(value) { store.backupAllMedia = value }

    fun backUpNow() = Backups.backUp(getApplication())

    fun restoreBackup(backup: Uri, projectsFolder: Uri) = Backups.restore(getApplication(), backup, projectsFolder)


    // ---- Portable archives (P2-16) ----------------------------------------------------------------------------

    /** Packs the open project and its media into the `.itedit.zip` the user just created at [destination]. */
    fun exportArchive(destination: Uri) = launchBusy {
        val doc = currentDoc() ?: return@launchBusy
        val playable = _state.value.playable ?: doc
        flushSave()
        val written = store.exportArchive(doc, playable, destination) { done, total -> busyProgress("Packing media $done of $total", done, total) }
        toast(
            if (written.skipped == 0) "Archive saved with ${written.packed} media files"
            else "Archive saved. ${written.skipped} missing files were left out",
        )
    }

    /** Unpacks an archive into the projects folder as a new project and opens it. */
    fun importArchive(archive: Uri) = launchBusy {
        val parent = store.projectsFolder
            ?: throw IllegalStateException("Choose where projects are saved first (Change where new projects are saved).")
        busyProgress("Unpacking archive")
        val (uri, doc) = store.importArchive(parent, archive)
        openLoaded(uri, doc, "Imported ${doc.name}")
    }

    // ---- Open-source templates (home) -----------------------------------------------------------------------

    private val templateCacheFile = File(app.filesDir, "catalog/templates.json")
    private val _templateCatalog = MutableStateFlow<TemplateCatalog?>(null)
    val templateCatalog: StateFlow<TemplateCatalog?> = _templateCatalog.asStateFlow()

    /** Shows the cached template list at once, then refreshes it from the network. False when offline and nothing is cached. */
    fun loadTemplateCatalog() {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { TemplateCatalog.parse(templateCacheFile.readText()) }.getOrNull()?.let { _templateCatalog.value = it }
                runCatching {
                    val text = FontLibrary.httpText(TemplateCatalog.URL)
                    _templateCatalog.value = TemplateCatalog.parse(text) // only text that parses is kept
                    templateCacheFile.parentFile?.mkdirs()
                    templateCacheFile.writeText(text)
                }.isSuccess
            }
            if (!ok && _templateCatalog.value == null) toast("Couldn't load templates. Check the connection and try again.")
        }
    }

    // ---- Updates bell (home) ----------------------------------------------------------------------------------

    private val updatesCacheFile = File(app.filesDir, "catalog/updates-feed.json")
    private val _updates = MutableStateFlow<List<UpdateItem>>(emptyList())
    val updates: StateFlow<List<UpdateItem>> = _updates.asStateFlow()
    private val _updatesSeen = MutableStateFlow(store.updatesSeen)
    val updatesSeen: StateFlow<String> = _updatesSeen.asStateFlow()
    private var updatesLoadedAt = 0L

    /** Shows the cached feed, then refreshes from GitHub at most every 6 hours. Failures keep the cache. */
    fun loadUpdates() {
        viewModelScope.launch(Dispatchers.IO) {
            if (_updates.value.isEmpty()) {
                runCatching { UpdatesFeed.decode(updatesCacheFile.readText()) }.getOrNull()?.let { _updates.value = it }
            }
            val now = System.currentTimeMillis()
            if (now - updatesLoadedAt < UPDATES_REFRESH_MS) return@launch
            updatesLoadedAt = now
            fun releases(repo: String, limit: Int) = runCatching {
                UpdatesFeed.parseReleases(repo, FontLibrary.httpText("https://api.github.com/repos/$repo/releases?per_page=10"), limit)
            }.getOrDefault(emptyList())
            val fresh = UpdatesFeed.merge(
                releases(UpdatesFeed.OWN_REPO, 3),
                UpdatesFeed.WATCHED.flatMap { releases(it, 1) },
                runCatching { UpdatesFeed.parseCurated(FontLibrary.httpText(UpdatesFeed.CURATED_URL)) }.getOrDefault(emptyList()),
            )
            if (fresh.isEmpty()) { updatesLoadedAt = 0; return@launch } // offline: try again next time
            val all = UpdatesFeed.merge(fresh, _updates.value) // a source that failed keeps its cached entries
            _updates.value = all
            updatesCacheFile.parentFile?.mkdirs()
            updatesCacheFile.writeText(UpdatesFeed.encode(all))
        }
    }

    private val _applying = MutableStateFlow<Pair<String, Int>?>(null)
    /** Id of the bell entry being downloaded and its percent (-1 = unknown). */
    val applying: StateFlow<Pair<String, Int>?> = _applying.asStateFlow()

    /** The installed build number, to tell whether a release in the bell is newer. */
    val installedBuild: Long by lazy {
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode }.getOrDefault(Long.MAX_VALUE)
    }

    /** The bell's button: downloads the entry's file, then installs ITEdit, adds the effect pack or adds the template. */
    fun applyUpdate(item: UpdateItem) {
        if (item.applyUrl.isEmpty() || _applying.value != null) return
        val app = getApplication<Application>()
        if (item.apply == UpdateItem.APPLY_APK && !app.packageManager.canRequestPackageInstalls()) {
            toast("Allow ITEdit to install apps, then tap Update again.")
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        viewModelScope.launch {
            _applying.value = item.id to -1
            val name = if (item.apply == UpdateItem.APPLY_APK) "downloads/ITEdit-update.apk" else "updates/" + FontLibrary.sha1(item.applyUrl)
            val file = File(app.filesDir, name)
            val ok = runCatching {
                WhisperModels.downloadTo(item.applyUrl, file, 1L) { _applying.value = item.id to it }
            }.onFailure { if (it is CancellationException) throw it }.isSuccess
            _applying.value = null
            if (!ok) { toast("Couldn't download it. Check the connection and try again."); return@launch }
            when (item.apply) {
                UpdateItem.APPLY_APK -> app.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(FileProvider.getUriForFile(app, "${app.packageName}.share", file), "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                UpdateItem.APPLY_SHADER -> shaderPacks.import(Uri.fromFile(file))
                UpdateItem.APPLY_TEMPLATE -> importArchive(Uri.fromFile(file))
            }
        }
    }


    fun markUpdatesSeen() {
        val newest = UpdatesFeed.newest(_updates.value)
        if (newest > store.updatesSeen) { store.updatesSeen = newest; _updatesSeen.value = newest }
    }

    /** The still of a template, downloaded once into the cache (null offline or when the entry has none). */
    suspend fun templateThumb(entry: TemplateCatalog.Entry): ImageBitmap? = withContext(Dispatchers.IO) {
        if (entry.thumb.isBlank()) return@withContext null
        val dir = File(getApplication<Application>().cacheDir, "template-thumbs").apply { mkdirs() }
        val file = File(dir, FontLibrary.sha1(entry.thumb) + ".jpg")
        runCatching {
            if (!file.exists()) File(file.path + ".tmp").apply { writeBytes(FontLibrary.httpBytes(entry.thumb)) }.renameTo(file)
            BitmapFactory.decodeFile(file.path)?.asImageBitmap()
        }.getOrNull()
    }

    /** Downloads an open-source template and opens it as a new project. */
    fun useOnlineTemplate(entry: TemplateCatalog.Entry) = launchBusy {
        busyProgress("Downloading ${entry.name}")
        val file = File(getApplication<Application>().cacheDir, "template-${FontLibrary.sha1(entry.id)}.zip")
        try {
            withContext(Dispatchers.IO) { file.writeBytes(FontLibrary.httpBytes(entry.url)) }
            val parent = store.projectsFolder
                ?: throw IllegalStateException("Choose where projects are saved first (Change where new projects are saved).")
            val taken = recents.value.mapTo(HashSet()) { it.name }
            val (uri, doc) = store.importArchive(parent, Uri.fromFile(file), ProjectStore.uniqueName(entry.name) { it in taken })
            openLoaded(uri, withTemplateFonts(doc), "Started from ${entry.name}")
        } finally {
            file.delete()
        }
    }

    // ---- Popular templates made on this phone (Update button on Home) -------------------------------------------

    private val popularDir get() = File(getApplication<Application>().filesDir, "popular-templates").apply { mkdirs() }
    private val _popularTemplates = MutableStateFlow<List<File>>(emptyList())
    val popularTemplates: StateFlow<List<File>> = _popularTemplates.asStateFlow()

    /** What the last Update found that ITEdit cannot do yet (look name, phrases), for the request box. */
    private val _popularMissing = MutableStateFlow<Pair<String, List<String>>?>(null)
    val popularMissing: StateFlow<Pair<String, List<String>>?> = _popularMissing.asStateFlow()

    fun loadPopularTemplates() {
        viewModelScope.launch {
            _popularTemplates.value = withContext(Dispatchers.IO) { popularDir.listFiles { f -> f.name.endsWith(ProjectArchive.EXTENSION) }.orEmpty().sortedByDescending { it.lastModified() } }
        }
    }

    /** Measures (and with a Gemini key describes) the video, saves the look as a preset and builds a template from it. */
    fun makePopularTemplate(uri: Uri, link: String) = launchBusy {
        busyProgress("Analysing the video")
        val app = getApplication<Application>()
        val result = LookFinder.analyse(app, uri, "Video look")
        busyProgress("Measuring its cuts and beats")
        val timing = LookFinder.timing(app, uri)
        withContext(Dispatchers.IO) {
            presetStore.save(result.preset)
            val photo = ByteArrayOutputStream().also { out ->
                val bmp = android.graphics.Bitmap.createBitmap(720, 1280, android.graphics.Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(bmp).drawRect(0f, 0f, 720f, 1280f, android.graphics.Paint().apply {
                    shader = android.graphics.LinearGradient(0f, 0f, 0f, 1280f, 0xFF6A6A6A.toInt(), 0xFF303030.toInt(), android.graphics.Shader.TileMode.CLAMP)
                })
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
            }.toByteArray()
            val name = result.preset.name.removePrefix(PopularLooks.PREFIX)
            val doc = PopularTemplates.document(
                "${System.currentTimeMillis()}", name, result.preset, PopularTemplates.photoRef(photo.size),
                PopularTemplates.slotLengths(timing?.sceneLengthsUs.orEmpty()), timing?.beatsUs.orEmpty(),
            )
            File(popularDir, "${System.currentTimeMillis()}-${name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_")}${ProjectArchive.EXTENSION}").outputStream().use {
                ProjectArchive.write(doc, it, { ByteArrayInputStream(photo) })
            }
        }
        _popularMissing.value = if (result.missing.isEmpty()) null else result.preset.name to result.missing + (if (link.isNotEmpty()) listOf("reference video: $link") else emptyList())
        loadPopularTemplates()
        loadPresets()
        toast(
            "Added \"${result.preset.name.removePrefix(PopularLooks.PREFIX)}\" to Popular templates" +
                (timing?.let { " · ${PopularTemplates.slotLengths(it.sceneLengthsUs).size} photo slots" + (it.bpm?.let { b -> " · ${b.roundToInt()} BPM beats" } ?: "") } ?: "") +
                if (result.usedAi) "" else " (add a Gemini key for a closer look)",
        )
    }

    fun useLocalTemplate(file: File) = launchBusy {
        busyProgress("Opening the template")
        val parent = store.projectsFolder
            ?: throw IllegalStateException("Choose where projects are saved first (Change where new projects are saved).")
        val taken = recents.value.mapTo(HashSet()) { it.name }
        val name = file.name.removeSuffix(ProjectArchive.EXTENSION).substringAfter('-')
        val (uri, doc) = store.importArchive(parent, Uri.fromFile(file), ProjectStore.uniqueName(name) { it in taken })
        openLoaded(uri, withTemplateFonts(doc), "Started from $name")
    }

    /** Gives every title that names a Google font family ([TitleStyle.fontFamily]) the library font, downloading it if needed. */
    private suspend fun withTemplateFonts(doc: ProjectDocument): ProjectDocument {
        val wanted = doc.titles.values.filter { it.fontKey == null && it.fontFamily != null }
            .associate { it.fontFamily!! to ElementCatalog.hasArabic(it.text) }
        if (wanted.isEmpty()) return doc
        val keys = HashMap<String, String?>()
        for ((family, arabic) in wanted) {
            var key = fonts.fonts.value.firstOrNull { it.family.equals(family, ignoreCase = true) }?.key
            if (key == null) {
                key = runCatching { fonts.downloadGoogle(ElementLibrary.googleFamily(family, arabic)).saved.firstOrNull()?.key }.getOrNull()
                if (key != null) fonts.refresh() else toast("Couldn't download the $family font; using the default until you're online.")
            }
            keys[family] = key
        }
        return doc.copy(titles = doc.titles.mapValues { (_, t) ->
            val family = t.fontFamily
            if (t.fontKey == null && family != null) t.copy(fontKey = keys[family]) else t
        })
    }

    // ---- Home library ---------------------------------------------------------------------------------------

    val library: StateFlow<List<LibraryItem>> = store.recents.map { rows ->
        rows.map { r ->
            LibraryItem(
                id = r.projectId, name = r.name, bundleUri = r.bundleUri, folder = r.folder,
                editedAtMs = r.modifiedAtMs.takeIf { it > 0 } ?: r.lastOpenedAtMs,
                createdAtMs = r.createdAtMs.takeIf { it > 0 } ?: r.lastOpenedAtMs,
                durationUs = r.durationUs, trashedAtMs = r.trashedAtMs, isTemplate = r.isTemplate,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var homeGrid: Boolean
        get() = store.homeGrid
        set(value) { store.homeGrid = value }

    var homeSort: LibrarySort
        get() = store.homeSort?.let { runCatching { LibrarySort.valueOf(it) }.getOrNull() } ?: LibrarySort.EDITED
        set(value) { store.homeSort = value.name }

    private fun rowOf(id: String): RecentProject? = recents.value.firstOrNull { it.projectId == id }

    fun moveToFolder(ids: List<String>, folder: String) = launchBusy {
        store.setFolder(ids, folder.trim())
        toast(if (folder.isBlank()) "Moved to Default" else "Moved to \"${folder.trim()}\"")
    }

    fun trash(ids: List<String>) = launchBusy {
        store.trash(ids)
        toast(if (ids.size == 1) "Deleted. You can restore it from Recently deleted for 30 days" else "Deleted ${ids.size} projects. You can restore them from Recently deleted for 30 days")
    }

    fun restore(ids: List<String>) = launchBusy {
        store.restore(ids)
        toast(if (ids.size == 1) "Restored" else "Restored ${ids.size} projects")
    }

    /** Deletes the bundles of [ids] (only ever called after the user confirmed, from the trash). */
    fun deleteForever(ids: List<String>) = launchBusy {
        var failed = 0
        var removed = 0
        for (id in ids) {
            val row = rowOf(id) ?: continue
            removed++
            if (!store.deleteForever(row)) failed++
            coverFiles(id).forEach(File::delete)
            coverSource(id).delete()
        }
        toast(if (removed == 0) "Nothing was deleted. Try again" else if (failed == 0) "Deleted" else "Removed from the list; $failed folders could not be deleted, remove them in Files")
    }

    fun rename(id: String, name: String) = launchBusy {
        val row = rowOf(id) ?: return@launchBusy
        store.rename(row, name.trim().ifEmpty { return@launchBusy })
    }

    /** Duplicate, or with [asTemplate] save a reusable template; with [open] the copy opens in the editor. */
    fun duplicate(id: String, asTemplate: Boolean = false, open: Boolean = false) = launchBusy {
        val row = rowOf(id) ?: return@launchBusy
        val taken = recents.value.mapTo(HashSet()) { it.name }
        val name = if (open || asTemplate) row.name else ProjectStore.uniqueName(row.name) { it in taken }
        val (uri, doc) = store.duplicate(row, name, asTemplate)
        coverFiles(id).first().takeIf { it.exists() }?.copyTo(coverFiles(doc.id).first(), overwrite = true)
        if (open) openLoaded(uri, doc, null)
        else toast(if (asTemplate) "Saved as a template. Find it under Templates" else "Duplicated as \"$name\"")
    }

    /** Packs a project from the home list into the `.itedit.zip` the user just created at [destination]. */
    fun exportArchive(id: String, destination: Uri) = launchBusy {
        val row = rowOf(id) ?: return@launchBusy
        val bundle = Uri.parse(row.bundleUri)
        val doc = store.load(bundle)
        val found = locator.locate(bundle, doc)
        val playable = Relink.playable(doc, found.uris, found.missing.mapTo(HashSet()) { it.id })
        val written = store.exportArchive(doc, playable, destination) { done, total -> busyProgress("Packing media $done of $total", done, total) }
        toast(
            if (written.skipped == 0) "Archive saved with ${written.packed} media files"
            else "Archive saved. ${written.skipped} missing files were left out",
        )
    }

    // Covers live in app storage: files/covers/<id>.jpg (automatic, redone after edits) and <id>-custom.jpg.
    private val coverLock = Mutex()
    private val _coverVersion = MutableStateFlow(0)

    /** Bumps when a custom cover changes, so the home grid reloads pictures. */
    val coverVersion: StateFlow<Int> = _coverVersion.asStateFlow()

    private fun coverFiles(id: String): List<File> {
        val dir = File(getApplication<Application>().filesDir, "covers")
        return listOf(File(dir, "$id$CUSTOM_COVER"), File(dir, "$id.jpg"))
    }

    /** [image] null goes back to the automatic cover. */
    fun setCover(id: String, image: Uri?) = launchBusy {
        val custom = coverFiles(id).first()
        withContext(Dispatchers.IO) {
            if (image == null) {
                custom.delete()
            } else {
                val ref = MediaRef(id, MediaKind.IMAGE, "cover", image.toString())
                val bitmap = FrameGrabber.still(getApplication(), ref, image, 0, COVER_PX)
                    ?: throw IllegalStateException("Couldn't read that picture")
                custom.parentFile?.mkdirs()
                custom.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            }
        }
        _coverVersion.update { it + 1 }
    }

    // ---- Video cover (VN-style): a timeline moment or a photo, with optional text; embedded on export --------

    private fun coverSource(id: String) = File(File(getApplication<Application>().filesDir, "covers"), "$id$COVER_SOURCE")

    /** Copies a picked photo into app storage as this project's cover source. True when it could be read. */
    suspend fun importCoverImage(image: Uri): Boolean = withContext(Dispatchers.IO) {
        val id = currentDoc()?.id ?: return@withContext false
        val ref = MediaRef(id, MediaKind.IMAGE, "cover", image.toString())
        val bitmap = FrameGrabber.still(getApplication(), ref, image, 0, COVER_SOURCE_PX) ?: return@withContext false
        CoverPainter.save(bitmap, coverSource(id), quality = 92)
        bitmap.recycle()
        true
    }

    /** What [cover] will look like, in the export frame shape. Null: nothing to show at that moment. */
    suspend fun coverPreview(cover: VideoCover, maxSide: Int = COVER_PREVIEW_PX): Bitmap? = withContext(Dispatchers.IO) {
        val doc = currentDoc() ?: return@withContext null
        val picture = if (cover.fromImage) {
            BitmapFactory.decodeFile(coverSource(doc.id).path)
        } else {
            val point = VideoCover.sourceAt(doc, VideoCover.frameUs(cover.atUs, doc.timeline.durationUs)) ?: return@withContext null
            val uri = _state.value.mediaUris[point.media.id] ?: point.media.bundledPath ?: point.media.originalUri
            FrameGrabber.still(getApplication(), point.media, Uri.parse(uri), point.sourceUs, maxSide)
        } ?: return@withContext null
        val (w, h) = _state.value.exportSettings.size
        val scale = maxSide.toFloat() / maxOf(w, h)
        val framed = CoverPainter.frame(picture, (w * scale).toInt(), (h * scale).toInt(), crop = cover.fromImage)
        picture.recycle()
        CoverPainter.paint(framed, cover)
    }

    /** Saves the video cover (null: back to automatic) and uses it as the home-screen cover too. One undo step. */
    fun setVideoCover(cover: VideoCover?) = launchBusy {
        val doc = currentDoc() ?: return@launchBusy
        commit(doc.copy(cover = cover))
        withContext(Dispatchers.IO) {
            val home = coverFiles(doc.id).first()
            if (cover == null) {
                home.delete()
                coverSource(doc.id).delete()
            } else {
                coverPreview(cover, COVER_PX)?.let { CoverPainter.save(it, home, quality = 85) }
            }
        }
        _coverVersion.update { it + 1 }
        toast(if (cover == null) "Automatic cover" else "Cover saved. It is added to MP4 and M4A exports")
    }

    /** The cover job for an export, or null when the project has none (or its photo is gone). */
    private fun exportCover(doc: ProjectDocument): ExportManager.Cover? {
        val cover = doc.cover ?: return null
        val source = coverSource(doc.id).takeIf { cover.fromImage }
        if (cover.fromImage && source?.isFile != true) return null
        return ExportManager.Cover(cover, VideoCover.frameUs(cover.atUs, doc.timeline.durationUs), source, coverFiles(doc.id).first())
    }

    /** The cover picture for [item]: custom, cached, or grabbed from its first visual clip. Null: no picture. */
    suspend fun cover(item: LibraryItem): ImageBitmap? = withContext(Dispatchers.IO) {
        val (custom, auto) = coverFiles(item.id)
        val file = when {
            custom.exists() -> custom
            auto.exists() && auto.lastModified() >= item.editedAtMs -> auto
            else -> coverLock.withLock { makeCover(item, auto) }
        } ?: return@withContext null
        runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
    }

    private suspend fun makeCover(item: LibraryItem, target: File): File? = runCatching {
        if (target.exists() && target.lastModified() >= item.editedAtMs) return@runCatching target
        val bundle = Uri.parse(item.bundleUri)
        val point = ProjectLibrary.coverPoint(store.load(bundle)) ?: return@runCatching null
        val uri = locator.locate(bundle, ProjectDocument(
            id = item.id, name = item.name, createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline.empty(), media = listOf(point.media),
        )).uris[point.media.id] ?: return@runCatching null
        val bitmap = FrameGrabber.still(getApplication(), point.media, Uri.parse(uri), point.sourceUs, COVER_PX)
            ?: return@runCatching null
        target.parentFile?.mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap.recycle()
        target
    }.getOrNull()

    fun collectMedia() = launchBusy {
        val uri = _state.value.bundleUri ?: return@launchBusy
        val doc = currentDoc() ?: return@launchBusy
        val target = store.mediaCopyFolder
        val (next, failed) = locator.collect(uri, doc, _state.value.mediaUris, target) { done, total ->
            busyProgress("Copying media $done of $total", done, total)
        }
        commit(next)
        flushSave()
        locateMedia()
        val where = target?.let { "\"${store.folderName(it)}\"" } ?: "the project folder"
        toast(if (failed == 0) "All media copied to $where" else "$failed files could not be copied")
    }

    /** Folder name "Copy media" saves into, or null for the project's own folder. */
    private val _mediaCopyFolder = MutableStateFlow(store.mediaCopyFolder?.let(store::folderName))
    val mediaCopyFolder: StateFlow<String?> = _mediaCopyFolder.asStateFlow()

    /** Remembers where "Copy media" saves until changed; null goes back to the project folder. */
    fun setMediaCopyFolder(tree: Uri?) {
        store.setMediaCopyFolder(tree)
        _mediaCopyFolder.value = store.mediaCopyFolder?.let(store::folderName)
    }

    /** Main track: reorder to last/first. Other lanes: end aligned with the timeline end, or start at 0. */
    fun moveClipToEdge(clipId: String, toEnd: Boolean) = edit { t ->
        val (track, clip) = t.findClip(clipId)
        if (track.kind == TrackKind.VIDEO && track.id == t.tracks.first { it.kind == TrackKind.VIDEO }.id) {
            Edits.reorder(t, clipId, if (toEnd) Int.MAX_VALUE else 0)
        } else {
            Edits.move(t, clipId, if (toEnd) maxOf(0L, t.durationUs - clip.durationUs) else 0L)
        }
    }

    fun deleteSelected() {
        val id = _state.value.selectedClipId ?: return
        edit { Links.delete(it, id) }
        select(null)
    }

    fun undo() {
        _state.value.history?.takeIf { it.canUndo }?.undo()?.let { setHistory(it) }
    }

    fun redo() {
        _state.value.history?.takeIf { it.canRedo }?.redo()?.let { setHistory(it) }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private fun tryEdit(edit: (Timeline) -> Timeline, record: Boolean) {
        val doc = currentDoc() ?: return
        try {
            val next = doc.copy(timeline = edit(doc.timeline))
            if (record) commit(next) else _state.update { it.copy(history = it.history?.replace(next)) }
        } catch (e: EditException) {
            if (record) toast(e.message ?: "Edit not possible")
        }
    }

    private fun commit(next: ProjectDocument) {
        val stamped = Captions.inheritPlacements(currentDoc() ?: next, next).copy(modifiedAtMs = System.currentTimeMillis())
        _state.update { it.copy(history = it.history?.push(stamped)) }
        onDocumentChanged(stamped)
    }

    private fun setHistory(h: History<ProjectDocument>) {
        // Undo/Redo may bring another frame ratio back with the document.
        val shape = FrameShape.of(h.present)
        _state.update { it.copy(history = h, exportSettings = if (it.exportSettings.aspect == shape) it.exportSettings else it.exportSettings.copy(aspect = shape)) }
        onDocumentChanged(h.present)
    }

    /**
     * "Original" frame: the first main-track picture or video decides the project's shape and resolution, so a new
     * or reopened project keeps the source's dimensions until another shape is picked.
     */
    private fun syncOriginalFrame(doc: ProjectDocument) {
        val s = _state.value.exportSettings
        if (s.aspect == AspectRatio.ORIGINAL) {
            val m = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull()
                ?.let { doc.mediaById(it.mediaId) }?.takeIf { it.width > 0 && it.height > 0 }
            val turned = m != null && m.rotationDegrees % 180 != 0
            val w = if (m == null) 0 else if (turned) m.height else m.width
            val h = if (m == null) 0 else if (turned) m.width else m.height
            if (w != s.originalW || h != s.originalH) {
                val short = ExportSettings.SHORT_SIDES.filter { it <= minOf(w, h) }.maxOrNull() ?: ExportSettings.SHORT_SIDES.first()
                // Resolution and bitrate follow the source only the first time it is known; later edits keep the user's choice.
                val next = if (w > 0 && s.originalW == 0) s.copy(originalW = w, originalH = h, shortSide = short, bitrateBps = ExportSettings.recommendedBitrate(short, s.fps, s.codec))
                else s.copy(originalW = w, originalH = h)
                _state.update { it.copy(exportSettings = next) }
            }
        }
        preview.outputAspect = _state.value.exportSettings.frameAspect
    }

    private fun onDocumentChanged(doc: ProjectDocument) {
        syncOriginalFrame(doc)
        preview.setPlan(planFor(doc))
        requestProxies()
        // Crash safety: journal first (one small DB row), then the debounced bundle save.
        val seq = ++journalSeq
        viewModelScope.launch {
            // Serialized so an older snapshot can never land after a newer one.
            journalLock.withLock {
                runCatching { store.journal(doc, seq) }.onFailure {
                    if (!journalFailureShown) {
                        journalFailureShown = true
                        toast("Crash recovery copy could not be written: ${it.message}")
                    }
                }
            }
        }
        scheduleSave()
    }

    // ---- Saving ---------------------------------------------------------------------------------------------

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            // A new edit (e.g. undo) cancels only the wait, never a write already under way.
            withContext(NonCancellable) { save() }
        }
    }

    /** Save now if a save is pending. Captures the document before the caller clears state. */
    private fun flushSave() {
        if (saveJob?.isActive == true) {
            saveJob?.cancel()
            val s = _state.value
            val doc = s.document ?: return
            val uri = s.bundleUri ?: return
            val history = s.history
            viewModelScope.launch { save(uri, doc, history) }
        }
    }

    private suspend fun save() {
        val s = _state.value
        save(s.bundleUri ?: return, s.document ?: return, s.history)
    }

    /** One write at a time, so a quick follow-up save never races the one still writing. */
    private val saveLock = Mutex()

    private suspend fun save(uri: Uri, doc: ProjectDocument, history: History<ProjectDocument>?) = saveLock.withLock {
        try {
            store.save(uri, doc)
            history?.let { h ->
                // Encoding up to 60 snapshots is heavy: keep it off the main thread.
                withContext(Dispatchers.Default) { runCatching { HistoryCodec.encode(h) }.getOrNull() }
                    ?.let { store.saveHistory(uri, it) }
            }
            backUpIfDue(AUTO_BACKUP_DELAY_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast("Could not save: ${e.message}")
        }
    }

    // ---- Helpers --------------------------------------------------------------------------------------------

    private fun currentDoc(): ProjectDocument? = _state.value.document

    private fun toast(text: String) = _state.update { it.copy(message = text) }

    private fun launchBusy(block: suspend () -> Unit) = viewModelScope.launch {
        _state.update { it.copy(busy = true, busyLabel = null, busyPercent = -1) }
        try {
            block()
        } catch (e: Exception) {
            toast(e.message ?: e.javaClass.simpleName)
        } finally {
            _state.update { it.copy(busy = false, busyLabel = null, busyPercent = -1) }
        }
    }

    /** Shows what the running busy step is doing; [total] of 0 leaves the percent unknown. */
    private fun busyProgress(label: String, done: Int = 0, total: Int = 0) {
        _state.update { it.copy(busyLabel = label, busyPercent = if (total > 0) percentOf(done, total) else -1) }
    }

    override fun onCleared() {
        preview.release()
    }

    companion object {
        private const val UPDATES_REFRESH_MS = 6 * 60 * 60 * 1000L
        const val DEFAULT_CAPTION_US = 2_000_000L
        private const val CUSTOM_COVER = "-custom.jpg"
        private const val COVER_PX = 480
        private const val COVER_PREVIEW_PX = 720
        private const val COVER_SOURCE_PX = 2048
        private const val COVER_SOURCE = "-source.jpg"
        const val MIN_PX_PER_S = 0.2f
        /** Share of the width a fitted timeline fills, leaving a small margin at both ends. */
        private const val FIT_FILL = 0.94f
        const val MAX_PX_PER_S = 2_400f
        private const val SAVE_DEBOUNCE_MS = 800L
        /** Quiet time after the last save before an automatic backup, so a busy edit session backs up once. */
        private const val AUTO_BACKUP_DELAY_MS = 2 * 60_000L
        private const val CLOSE_BACKUP_DELAY_MS = 3_000L
        /** [EditorUiState.fontsBusy] key while phone files are being imported. */
        const val IMPORTING = "\u0000import"
    }
}
