package dev.itedit.feature.editor

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.itedit.core.media.MediaImporter
import dev.itedit.core.media.PreviewController
import dev.itedit.core.project.History
import dev.itedit.core.project.ImportPlanner
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.ExportSettings
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.project.RenderPlan
import dev.itedit.core.storage.ProjectDatabase
import dev.itedit.core.storage.ProjectStore
import dev.itedit.core.storage.RecentProject
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class EditorUiState(
    val history: History<ProjectDocument>? = null,
    val bundleUri: Uri? = null,
    val selectedClipId: String? = null,
    val playheadUs: Long = 0,
    /** Timeline zoom: pixels per second. */
    val pxPerSecond: Float = 120f,
    val isPlaying: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    /** Last-used export settings for this session. */
    val exportSettings: ExportSettings = ExportSettings(),
    /** Font chosen in the font picker (document URI); subtitle styling (P1-08) uses it. */
    val fontKey: String? = null,
    val fontsRefreshing: Boolean = false,
) {
    val document: ProjectDocument? get() = history?.present
}

/**
 * Single source of UI state for home + editor. Every edit goes through [Edits] and is recorded in [History];
 * live drags use [History.replace] and commit one undo step at the end.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val store = ProjectStore(app, ProjectDatabase.create(app))
    private val importer = MediaImporter(app)
    val preview = PreviewController(app)
    val fonts = FontLibrary(app)

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    val recents: StateFlow<List<RecentProject>> =
        store.recents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var saveJob: Job? = null
    private var journalSeq = System.currentTimeMillis()
    private val journalLock = Mutex()
    private var journalFailureShown = false
    private var positionJob: Job? = null

    // ---- Projects -------------------------------------------------------------------------------------------

    fun newProject(parentTree: Uri) = launchBusy {
        val now = System.currentTimeMillis()
        val name = "Project " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(now))
        val doc = ProjectDocument(
            id = UUID.randomUUID().toString(), name = name, createdAtMs = now, modifiedAtMs = now,
            timeline = Timeline.empty(),
        )
        val uri = store.create(parentTree, doc)
        openLoaded(uri, doc, null)
    }

    fun open(bundleUri: Uri) = launchBusy {
        val opened = store.open(bundleUri)
        val note = when {
            opened.recoveredFromJournal -> "Restored unsaved changes"
            opened.recoveredFromBackup -> "project.json was damaged; opened the last good save"
            else -> null
        }
        openLoaded(bundleUri, opened.document, note)
    }

    fun close() {
        flushSave()
        preview.pause()
        positionJob?.cancel()
        _state.value = EditorUiState()
    }

    private fun openLoaded(uri: Uri, doc: ProjectDocument, note: String?) {
        _state.value = EditorUiState(history = History(present = doc), bundleUri = uri, message = note)
        preview.setPlan(RenderPlan.from(doc))
        preview.seekTo(0)
        positionJob?.cancel()
        positionJob = viewModelScope.launch {
            preview.positionUpdates().collect { pos ->
                val playing = preview.isPlaying
                _state.update { s ->
                    if (playing) s.copy(playheadUs = pos, isPlaying = true)
                    else if (s.isPlaying) s.copy(isPlaying = false) else s
                }
            }
        }
    }

    // ---- Import ---------------------------------------------------------------------------------------------

    fun import(uris: List<Uri>) = launchBusy {
        if (uris.isEmpty()) return@launchBusy
        val batch = importer.import(uris)
        val doc = currentDoc() ?: return@launchBusy
        val placed = ImportPlanner.place(doc, batch.media, _state.value.playheadUs) { UUID.randomUUID().toString() }
        var next = placed.document
        batch.subtitles.forEach { (_, cues) -> next = addSubtitles(next, cues) }
        commit(next)
        val problems = batch.errors + placed.skipped.map { "${it.displayName} has no duration" }
        if (problems.isNotEmpty()) toast(problems.joinToString("\n"))
    }

    /** Subtitle cues go on the first subtitle track as one clip per cue; overlapping cues are clipped. */
    private fun addSubtitles(doc: ProjectDocument, cues: List<SubtitleCue>): ProjectDocument {
        val track = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.SUBTITLE && !it.locked } ?: return doc
        val clips = track.clips.toMutableList()
        val kept = mutableListOf<SubtitleCue>()
        var lastEnd = clips.maxOfOrNull { it.endUs } ?: 0L
        for (cue in cues.sortedBy { it.startUs }) {
            val start = maxOf(cue.startUs, lastEnd)
            if (cue.endUs <= start) continue
            val fixed = cue.copy(startUs = start)
            clips += Clip(UUID.randomUUID().toString(), ProjectDocument.SUBTITLE_MEDIA_PREFIX + track.id, start, 0, cue.endUs - start)
            kept += fixed
            lastEnd = cue.endUs
        }
        val timeline = doc.timeline.copy(tracks = doc.timeline.tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
        val subs = doc.subtitles + (track.id to (doc.subtitles[track.id].orEmpty() + kept))
        return doc.copy(timeline = timeline, subtitles = subs)
    }

    // ---- Playback -------------------------------------------------------------------------------------------

    fun togglePlay() {
        preview.togglePlay()
    }

    fun seekTo(timeUs: Long) {
        val doc = currentDoc() ?: return
        val t = doc.timeline.frameRate.snap(timeUs.coerceIn(0, doc.timeline.durationUs))
        _state.update { it.copy(playheadUs = t) }
        preview.seekTo(t)
    }

    fun stepFrames(frames: Int) {
        val fr = currentDoc()?.timeline?.frameRate ?: return
        seekTo(fr.timeOfFrame(fr.frameAt(_state.value.playheadUs) + frames))
    }

    fun zoom(factor: Float) = _state.update { it.copy(pxPerSecond = (it.pxPerSecond * factor).coerceIn(MIN_PX_PER_S, MAX_PX_PER_S)) }

    // ---- Selection and edits --------------------------------------------------------------------------------

    fun select(clipId: String?) {
        _state.update { it.copy(selectedClipId = clipId) }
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

    fun splitAtPlayhead() {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.split(it, id, _state.value.playheadUs, UUID.randomUUID().toString()) }
    }

    fun duplicateSelected() {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.duplicate(it, id, UUID.randomUUID().toString()) }
    }

    fun nudgeSelected(frames: Int) {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.nudge(it, id, frames) }
    }

    /** Save immediately (app going to background). */
    fun saveNow() = flushSave()

    // ---- Export ----------------------------------------------------------------------------------------------

    fun setExportSettings(settings: ExportSettings) = _state.update { it.copy(exportSettings = settings) }

    /** Render the current document into [destination] (a SAF document the user just created). */
    fun export(destination: Uri) {
        val doc = currentDoc() ?: return
        flushSave()
        preview.pause()
        ExportManager.start(
            getApplication(),
            ExportManager.Request(RenderPlan.from(doc), _state.value.exportSettings, destination, doc.name),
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

    fun pickFont(key: String) = _state.update { it.copy(fontKey = key) }

    fun deleteSelected() {
        val id = _state.value.selectedClipId ?: return
        edit { Edits.delete(it, id) }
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
        val stamped = next.copy(modifiedAtMs = System.currentTimeMillis())
        _state.update { it.copy(history = it.history?.push(stamped)) }
        onDocumentChanged(stamped)
    }

    private fun setHistory(h: History<ProjectDocument>) {
        _state.update { it.copy(history = h) }
        onDocumentChanged(h.present)
    }

    private fun onDocumentChanged(doc: ProjectDocument) {
        preview.setPlan(RenderPlan.from(doc))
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
            save()
        }
    }

    /** Save now if a save is pending. Captures the document before the caller clears state. */
    private fun flushSave() {
        if (saveJob?.isActive == true) {
            saveJob?.cancel()
            val s = _state.value
            val doc = s.document ?: return
            val uri = s.bundleUri ?: return
            viewModelScope.launch { save(uri, doc) }
        }
    }

    private suspend fun save() {
        val s = _state.value
        save(s.bundleUri ?: return, s.document ?: return)
    }

    private suspend fun save(uri: Uri, doc: ProjectDocument) {
        runCatching { store.save(uri, doc) }.onFailure { toast("Could not save: ${it.message}") }
    }

    // ---- Helpers --------------------------------------------------------------------------------------------

    private fun currentDoc(): ProjectDocument? = _state.value.document

    private fun toast(text: String) = _state.update { it.copy(message = text) }

    private fun launchBusy(block: suspend () -> Unit) = viewModelScope.launch {
        _state.update { it.copy(busy = true) }
        try {
            block()
        } catch (e: Exception) {
            toast(e.message ?: e.javaClass.simpleName)
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    override fun onCleared() {
        preview.release()
    }

    companion object {
        const val MIN_PX_PER_S = 8f
        const val MAX_PX_PER_S = 2_400f
        private const val SAVE_DEBOUNCE_MS = 800L
    }
}
