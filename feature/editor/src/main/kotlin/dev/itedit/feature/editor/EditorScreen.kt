package dev.itedit.feature.editor

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import dev.itedit.core.media.MediaImporter
import dev.itedit.core.media.ThumbnailCache
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.AspectRatio
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ClipProcess
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.PresetPart
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.project.Titles
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Animated
import dev.itedit.core.timeline.EditMode
import dev.itedit.core.timeline.Edits
import dev.itedit.core.project.Silences
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.project.ExportFormat
import dev.itedit.core.project.LaneExport
import dev.itedit.core.timeline.TrackKind

/** App root: the projects home when nothing is open, otherwise the editor. */
@Composable
fun ITEditRoot(vm: EditorViewModel = viewModel()) {
    val state by vm.screenState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
    }
    // The media picker covers the whole screen: for a new project from home, or "Media" in the editor.
    var picker by rememberSaveable { mutableStateOf(false) }
    // Link downloader (null = closed, "" = open and empty, else a link from the share sheet).
    var linkSheet by rememberSaveable { mutableStateOf<String?>(null) }
    var googleAi by rememberSaveable { mutableStateOf(false) }
    // Survives rotation / process death while the folder picker is open (stored as strings).
    var pendingNew by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val chooseProjectsFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val uris = pendingNew
        pendingNew = null
        if (tree != null && uris != null) vm.newProjectWith(tree, uris.map(Uri::parse))
    }
    fun startProject(uris: List<Uri>) {
        picker = false
        val folder = vm.projectsFolder
        if (folder != null) {
            vm.newProjectWith(folder, uris)
        } else {
            // First project only: ask where projects live; remembered afterwards.
            pendingNew = uris.map(Uri::toString)
            chooseProjectsFolder.launch(null)
        }
    }
    val incoming by IncomingShare.pending.collectAsStateWithLifecycle()
    LaunchedEffect(incoming) {
        val item = incoming ?: return@LaunchedEffect
        IncomingShare.consume()
        picker = false
        when {
            item.uris.isNotEmpty() -> if (state.document == null) startProject(item.uris) else vm.import(item.uris)
            item.link != null -> linkSheet = item.link
        }
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) {
            val doc = state.document
            if (doc == null) HomeScreen(vm, onNewProject = { picker = true }) else EditorScreen(vm, state, doc) { picker = true }
            if (picker) {
                if (doc == null) {
                    MediaPicker(
                        title = "New project",
                        onDismiss = { picker = false },
                        onPicked = ::startProject,
                        onSkip = { startProject(emptyList()) },
                        onLink = { picker = false; linkSheet = "" },
                        onGoogleAi = { picker = false; googleAi = true },
                    )
                } else {
                    MediaPicker(
                        title = "Add media",
                        onDismiss = { picker = false },
                        onPicked = { picker = false; vm.import(it) },
                        onLink = { picker = false; linkSheet = "" },
                        onGoogleAi = { picker = false; googleAi = true },
                    )
                }
            }
            if (googleAi) GoogleAiSheet(onDismiss = { googleAi = false }, onBringBack = { googleAi = false; picker = true })
            linkSheet?.let { link ->
                LinkSheet(
                    initialLink = link,
                    onDismiss = { linkSheet = null },
                    onFiles = { uris -> linkSheet = null; if (doc == null) startProject(uris) else vm.import(uris) },
                )
            }
            JobStrip(state, Modifier.align(Alignment.TopCenter))
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EditorScreen(vm: EditorViewModel, state: EditorUiState, doc: ProjectDocument, onAddMedia: () -> Unit) {
    BackHandler { vm.close() }
    // The playhead moves while playing, so only what must follow it reads it (the timeline in its draw phase, the
    // timecode and the preview overlays in their own composables); `state` itself carries playheadUs = 0.
    val playhead = vm.playhead.collectAsStateWithLifecycle()
    val playheadNow: () -> Long = remember(playhead) { { playhead.value } }
    val context = LocalContext.current
    val density = LocalDensity.current
    var thumbVersion by remember { mutableIntStateOf(0) }
    val thumbnails = remember(doc.id) {
        ThumbnailCache(context, with(density) { 60.dp.roundToPx() }) { thumbVersion++ }
    }
    val waveforms = remember(doc.id) { WaveformCache(context) { thumbVersion++ } }
    DisposableEffect(waveforms) { onDispose { waveforms.release() } }
    DisposableEffect(Unit) { onDispose { vm.preview.pause() } }
    val captionPanel = remember(doc.id) { CaptionPanelState() }
    val textPanel = remember(doc.id) { TextPanelState() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { captionPanel.commit(vm); vm.saveNow() }

    val pickDocs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.import(it) }
    val pickOverlay = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { vm.importOverlay(it) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.import(it) }

    var showExport by remember { mutableStateOf(false) }
    var exportLane by remember { mutableStateOf<String?>(null) }
    val exportLanes = remember(doc.timeline) { LaneExport.lanes(doc) }
    val lane = exportLanes.firstOrNull { it.trackId == exportLane }
    val exportStatus by ExportManager.status.collectAsStateWithLifecycle()
    val saveArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportArchive(uri)
    }
    val saveExport = rememberLauncherForActivityResult(CreateTypedDocument()) { uri ->
        if (uri != null) vm.export(uri, lane?.trackId)
    }
    // The progress notification needs this on Android 13+; export runs either way.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        saveExport.launch(state.exportSettings.format.let { "${doc.name}${lane?.let { l -> " - ${l.label}" } ?: ""}.${it.extension}" to it.mimeType })
    }
    fun startExport() {
        showExport = false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            saveExport.launch(state.exportSettings.format.let { "${doc.name}${lane?.let { l -> " - ${l.label}" } ?: ""}.${it.extension}" to it.mimeType })
        }
    }
    var showCover by remember { mutableStateOf(false) }
    // Export frame guide: outlines the exact export area and shows its pixel size.
    var showFrame by rememberSaveable { mutableStateOf(false) }
    if (showCover) CoverSheet(vm, doc, playhead.value, onDismiss = { showCover = false })
    val saveCaptions = rememberCaptionSaver(vm)
    if (showExport) {
        ExportSheet(
            settings = state.exportSettings,
            durationUs = lane?.durationUs ?: doc.timeline.durationUs,
            hasCaptions = doc.timeline.tracks.any { t -> t.clips.any(Captions::isCaption) },
            hasHdr = doc.media.any { it.isHdr },
            onChange = vm::setExportSettings,
            onExport = { startExport() },
            onDismiss = { showExport = false },
            hasCover = doc.cover != null,
            onCover = { showExport = false; showCover = true },
            lanes = exportLanes,
            laneId = lane?.trackId,
            onExportCaptions = { saveCaptions(it, doc.name) },
            onLane = { id ->
                exportLane = id
                val kind = exportLanes.firstOrNull { it.trackId == id }?.kind
                val format = state.exportSettings.format
                if (kind == TrackKind.AUDIO && format.video) vm.setExportSettings(state.exportSettings.copy(format = ExportFormat.M4A))
                else if (kind != TrackKind.AUDIO && lane?.kind == TrackKind.AUDIO && !format.video) vm.setExportSettings(state.exportSettings.copy(format = ExportFormat.MP4))
            },
        )
    }
    var showFonts by remember { mutableStateOf(false) }
    var showAdjust by remember { mutableStateOf(false) }
    val selectedMediaClip = doc.timeline.tracks.flatMap { it.clips }
        .firstOrNull { it.id == state.selectedClipId && !Captions.isCaption(it) }
    val gestureClip by rememberUpdatedState(selectedMediaClip)
    val titleLayersNow by rememberUpdatedState(remember(doc) { Titles.layers(doc) })
    if (showAdjust && selectedMediaClip != null) {
        AdjustSheet(vm, doc, selectedMediaClip, playhead.value, onDismiss = { showAdjust = false })
    }
    var showColor by remember { mutableStateOf(false) }
    val selectedMedia = selectedMediaClip?.let { doc.mediaById(it.mediaId) }
    val colorClip = selectedMediaClip?.takeIf { selectedMedia != null && selectedMedia.kind != MediaKind.AUDIO }
    if (showColor && colorClip != null) {
        ColorSheet(vm, colorClip, playhead.value, onDismiss = { showColor = false })
    }
    var showEffects by remember { mutableStateOf(false) }
    if (showEffects && colorClip != null) {
        EffectsSheet(vm, colorClip, onDismiss = { showEffects = false })
    }
    var showMotion by remember { mutableStateOf(false) }
    var rotationGuide by remember { mutableIntStateOf(GUIDE_NONE) }
    val motionPhoto = colorClip?.let { c -> doc.mediaById(c.mediaId)?.takeIf { it.kind == MediaKind.IMAGE } }
    if (showMotion && colorClip != null && motionPhoto != null) {
        state.playable?.mediaById(colorClip.mediaId)?.let { MotionSheet(vm, colorClip, it, onDismiss = { showMotion = false }) }
    }
    var showKey by remember { mutableStateOf(false) }
    val keyClip = colorClip?.takeIf { c -> doc.timeline.tracks.any { t -> t.kind == TrackKind.OVERLAY && t.clips.any { it.id == c.id } } }
    if (showKey && keyClip != null) {
        ChromaKeySheet(vm, keyClip, onDismiss = { showKey = false })
    }
    var showTag by remember { mutableStateOf(false) }
    if (showTag && selectedMediaClip != null) {
        TagSheet(vm, selectedMediaClip, onDismiss = { showTag = false })
    }
    var showMask by remember { mutableStateOf(false) }
    if (showMask && colorClip != null) {
        MaskSheet(vm, colorClip, onDismiss = { showMask = false })
    }
    var showErase by remember { mutableStateOf(false) }
    val erasePlayable = colorClip?.let { state.playable?.mediaById(it.mediaId) }
    if (showErase && colorClip != null && erasePlayable != null) {
        EraseEditor(vm, colorClip, erasePlayable, colorClip.sourceAt(playhead.value), onDismiss = { showErase = false })
    }
    var showRetouch by remember { mutableStateOf(false) }
    if (showRetouch && colorClip != null && erasePlayable != null) {
        RetouchSheet(vm, colorClip, erasePlayable, colorClip.sourceAt(playhead.value)) { showRetouch = false }
    }
    var showCutout by remember { mutableStateOf(false) }
    if (showCutout && colorClip != null && erasePlayable != null) {
        val blendBase = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull { playhead.value in it }
            ?.takeIf { it.id != colorClip.id }?.let { b -> state.playable?.mediaById(b.mediaId)?.let { b to it } }
        CutoutSheet(vm, colorClip, erasePlayable, colorClip.sourceAt(playhead.value), keyClip != null, blendBase?.first?.let { b -> blendBase.second to b.sourceAt(playhead.value) }) { showCutout = false }
    }
    var showFocus by remember { mutableStateOf(false) }
    if (showFocus && colorClip != null && erasePlayable != null) {
        FocusSheet(vm, colorClip, erasePlayable, colorClip.sourceAt(playhead.value)) { showFocus = false }
    }
    var showTrack by remember { mutableStateOf(false) }
    fun trackTarget(): Triple<Clip, Clip, MediaRef>? {
        val at = playhead.value
        val base = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.firstOrNull { at in it } ?: return null
        val media = state.playable?.mediaById(base.mediaId)?.takeIf { it.kind == MediaKind.VIDEO } ?: return null
        val layer = selectedMediaClip?.takeIf { c -> at in c && doc.timeline.tracks.any { t -> t.kind != TrackKind.VIDEO && t.kind != TrackKind.AUDIO && t.clips.any { it.id == c.id } } }
            ?: return null
        return Triple(layer, base, media)
    }
    if (showTrack) trackTarget()?.let { (layer, base, media) ->
        TrackEditor(vm, layer, base, media, playhead.value, onDismiss = { showTrack = false })
    }
    var showAudio by remember { mutableStateOf(false) }
    var showVoiceFx by remember { mutableStateOf(false) }
    var showUpscale by remember { mutableStateOf(false) }
    val audioClip = selectedMediaClip?.takeIf { selectedMedia != null && selectedMedia.kind != MediaKind.IMAGE }
    if (showAudio && audioClip != null) {
        val onMain = doc.timeline.tracks.any { t -> t.kind == TrackKind.VIDEO && t.clips.any { it.id == audioClip.id } }
        AudioSheet(vm, audioClip, canDuck = !onMain, onDismiss = { showAudio = false })
    }
    if (showUpscale && selectedMediaClip != null) {
        UpscaleSheet(
            video = doc.mediaById(selectedMediaClip.mediaId)?.kind == MediaKind.VIDEO,
            onPick = { p, t -> vm.processClip(selectedMediaClip.id, p, t) },
            onDismiss = { showUpscale = false },
        )
    }
    if (showVoiceFx && audioClip != null) {
        VoiceFxSheet(onPick = { vm.processClip(audioClip.id, it) }, onDismiss = { showVoiceFx = false })
    }
    var showScopes by remember { mutableStateOf(false) }
    if (showScopes) ScopesSheet(doc, state.playable ?: doc, playhead.value, onDismiss = { showScopes = false })
    var showAi by remember { mutableStateOf(false) }
    var aiStartTab by remember { mutableIntStateOf(0) }
    var showSilences by remember { mutableStateOf(false) }
    var showHighlights by remember { mutableStateOf(false) }
    var showFillers by remember { mutableStateOf(false) }
    var showTranscript by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showShorts by remember { mutableStateOf(false) }
    var showAutoCaptions by remember { mutableStateOf(false) }
    var showReframe by remember { mutableStateOf(false) }
    var showScript by remember { mutableStateOf(false) }
    var showQuran by remember { mutableStateOf(false) }
    var showImageGen by remember { mutableStateOf(false) }
    var showAnimGen by remember { mutableStateOf(false) }
    var showCommand by remember { mutableStateOf(false) }
    if (showAi) {
        AiSheet(
            vm.captionAi,
            startTab = aiStartTab,
            onSilences = { showAi = false; showSilences = true },
            onHighlights = { showAi = false; showHighlights = true },
            onFillers = { showAi = false; showFillers = true },
            onTranscript = { showAi = false; showTranscript = true },
            onSearch = { showAi = false; showSearch = true },
            onShorts = { showAi = false; showShorts = true },
            onReframe = { showAi = false; showReframe = true },
            onScript = { showAi = false; showScript = true },
            onQuran = { showAi = false; showQuran = true },
            onImageGen = { showAi = false; showImageGen = true },
            onAnimate = { showAi = false; showAnimGen = true },
            onCommand = { showAi = false; showCommand = true },
            onDismiss = { showAi = false; aiStartTab = 0 },
        )
    }
    if (showAnimGen) AnimGenSheet(vm.animGen, { vm.elements.previewFont(it) }, onDismiss = { showAnimGen = false })
    if (showImageGen) ImageGenSheet(vm.imageGen, vm.captionAi.settings, onDismiss = { showImageGen = false })
    if (showCommand) {
        val playable = state.playable ?: doc
        CommandSheet(
            vm, doc, vm.captionAi.settings,
            silences = { t -> Silences.find(t, { c -> playable.mediaById(c.mediaId)?.takeIf { it.audioSampleRate > 0 }?.let(waveforms::get) }) },
            onDismiss = { showCommand = false },
        )
    }
    if (showScript) ScriptSheet(vm, doc, onDismiss = { showScript = false })
    if (showQuran) {
        val span = selectedMediaClip
        QuranSheet(vm, doc, span?.startUs ?: 0L, span?.endUs ?: doc.timeline.durationUs, onDismiss = { showQuran = false })
    }
    if (showFillers) FillerSheet(vm, doc, onDismiss = { showFillers = false })
    if (showShorts) ShortsSheet(vm, doc, onMakeCaptions = { showAutoCaptions = true }, onDismiss = { showShorts = false })
    if (showSearch) FootageSearchSheet(vm, doc, onMakeCaptions = { showAutoCaptions = true }, onDismiss = { showSearch = false })
    if (showTranscript) TranscriptSheet(vm, doc, onMakeCaptions = { showAutoCaptions = true }, onDismiss = { showTranscript = false })
    if (showReframe) {
        val videoId = selectedMediaClip?.takeIf { selectedMedia?.kind == MediaKind.VIDEO }?.id
        val pick = selectedMediaClip?.takeIf { videoId != null }?.let { c -> selectedMedia?.let { ReframePick(it, c.sourceAt(playhead.value).coerceIn(c.sourceStartUs, c.sourceEndUs)) } }
        ReframeSheet(vm, state.exportSettings.aspect, videoId, pick, onDismiss = { showReframe = false })
    }
    if (showHighlights) {
        HighlightsSheet(vm, doc, state.playable ?: doc, waveforms, thumbVersion, onDismiss = { showHighlights = false })
    }
    if (showSilences) {
        SilenceSheet(vm, doc, state.playable ?: doc, waveforms, thumbVersion, onDismiss = { showSilences = false })
    }
    CaptionAiDialogs(vm.captionAi, onAddTitle = { vm.addTitle(TitleStyle(text = it)) })
    var showMixer by remember { mutableStateOf(false) }
    // Double-tap on any clip (timeline or preview) opens its editor: caption panel, text panel, mixer for sound, adjust for picture.
    val editClip: (String) -> Unit = { id ->
        val c = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == id }
        if (c != null) {
            vm.select(id)
            when {
                Captions.isCaption(c) -> captionPanel.edit(vm, id)
                Titles.isTitle(c) -> textPanel.open(id)
                doc.mediaById(c.mediaId)?.kind == MediaKind.AUDIO -> showMixer = true
                else -> showAdjust = true
            }
        }
    }
    var lastPreviewTap by remember { mutableStateOf(0L) }
    var showBeats by remember { mutableStateOf(false) }
    val beatMedia = audioClip?.let { c -> (state.playable ?: doc).mediaById(c.mediaId)?.takeIf { it.audioSampleRate > 0 } }
    if (showBeats && audioClip != null && beatMedia != null) {
        BeatSheet(vm, audioClip, beatMedia, waveforms, thumbVersion, onDismiss = { showBeats = false })
    }
    var showVoiceover by remember { mutableStateOf(false) }
    var showTts by remember { mutableStateOf(false) }
    var showMusic by remember { mutableStateOf(false) }
    var musicQuery by remember { mutableStateOf("") }
    var showMatch by remember { mutableStateOf(false) }
    var showStock by remember { mutableStateOf(false) }
    var stockSpot by remember { mutableStateOf<Triple<String, Long, Long>?>(null) } // words, timeline start, length from a B-roll spot
    val matchClip = selectedMediaClip?.takeIf { c -> doc.mediaById(c.mediaId)?.kind == MediaKind.VIDEO }
    if (showMatch && matchClip != null) {
        MatchSheet(vm, matchClip, onMusic = { q -> musicQuery = q; showMatch = false; showMusic = true },
            onStock = { q, at, len -> stockSpot = Triple(q, at, len); showMatch = false; showStock = true }, onDismiss = { showMatch = false })
    }
    var showPolish by remember { mutableStateOf(false) }
    val polishClip = selectedMediaClip?.takeIf { c -> doc.mediaById(c.mediaId)?.kind.let { it == MediaKind.VIDEO || it == MediaKind.AUDIO } }
    if (showPolish && polishClip != null) {
        val m = doc.mediaById(polishClip.mediaId)
        PolishSheet(vm, polishClip, hasSound = (m?.audioSampleRate ?: 0) > 0, isVideo = m?.kind == MediaKind.VIDEO, onDismiss = { showPolish = false })
    }
    if (showStock) {
        StockSheet(vm, playhead.value, initialQuery = stockSpot?.first.orEmpty(), atUs = stockSpot?.second, maxUs = stockSpot?.third ?: 0, onDismiss = { showStock = false; stockSpot = null })
    }
    if (showMusic) {
        MusicSheet(vm, playhead.value, initialQuery = musicQuery, onDismiss = { showMusic = false; musicQuery = "" })
    }
    if (showTts) {
        TtsSheet(vm, playhead.value, onDismiss = { showTts = false })
    }
    if (showVoiceover) {
        VoiceoverSheet(vm, playhead.value, onDismiss = { showVoiceover = false })
    }
    if (showMixer) {
        MixerSheet(vm, doc, state.playable ?: doc, playhead.value, waveforms, onDismiss = { showMixer = false })
    }
    var showCanvas by remember { mutableStateOf(false) }
    val canvasClip = colorClip?.takeIf { c -> doc.timeline.tracks.any { t -> t.kind == TrackKind.VIDEO && t.clips.any { it.id == c.id } } }
    if (showCanvas && canvasClip != null) {
        CanvasSheet(vm, canvasClip, onDismiss = { showCanvas = false })
    }
    var showTransition by remember { mutableStateOf(false) }
    var showAnim by remember { mutableStateOf(false) }
    var showSpot by remember { mutableStateOf(false) }
    if (showSpot && colorClip != null) SpotSheet(vm, colorClip) { showSpot = false }
    if (showAnim && colorClip != null) AnimationSheet(vm, colorClip) { showAnim = false }
    // Any main-track clip: a cut into the next clip, or a head/tail transition at a gap or the ends (N-34).
    val transitionClip = colorClip?.takeIf { c ->
        doc.timeline.tracks.any { t -> t.kind == TrackKind.VIDEO && t.clips.any { it.id == c.id } } || Edits.nextAdjacent(doc.timeline, c.id) != null
    }
    if (showTransition && transitionClip != null) {
        TransitionSheet(
            vm, transitionClip,
            hasNext = Edits.nextAdjacent(doc.timeline, transitionClip.id) != null,
            hasPrevious = Edits.previousAdjacent(doc.timeline, transitionClip.id) != null,
            onDismiss = { showTransition = false },
        )
    }
    var showSpeed by remember { mutableStateOf(false) }
    val speedClip = selectedMediaClip?.takeIf { selectedMedia != null && selectedMedia.kind != MediaKind.IMAGE }
    val titleClip = selectedMediaClip?.takeIf(Titles::isTitle)
    // The docked text panel (P3-06a) edits this title; it closes when the title is gone (deleted, undone).
    val textClip = textPanel.clipId?.let { id -> doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id && Titles.isTitle(it) } } }
    LaunchedEffect(textClip == null) { if (textClip == null) textPanel.close() }
    // The timeline stays usable beside the panel: tapping another title there switches the panel to it.
    LaunchedEffect(state.selectedClipId) {
        val id = state.selectedClipId
        if (id != null && textPanel.open && id != textPanel.clipId &&
            doc.timeline.tracks.any { t -> t.clips.any { it.id == id && Titles.isTitle(it) } }) textPanel.open(id)
    }
    if (showSpeed && speedClip != null) {
        SpeedSheet(vm, speedClip, onDismiss = { showSpeed = false })
    }
    // Several clips picked: Speed, Filters and Volume open on the last picked clip, then copy that setting to the rest.
    var batchTool by remember { mutableStateOf<PresetPart?>(null) }
    val batchLead = state.multiSelect?.takeIf { it.size >= 2 }?.lastOrNull { id ->
        doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id } }?.let { c -> !Captions.isCaption(c) && doc.mediaById(c.mediaId) != null } == true
    }?.let { id -> doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id } } }
    val batchPart = batchTool
    if (batchPart != null && batchLead != null) {
        val closeBatch = { vm.copyPartToPicked(batchLead.id, batchPart); batchTool = null }
        when (batchPart) {
            PresetPart.SPEED -> SpeedSheet(vm, batchLead, onDismiss = closeBatch)
            PresetPart.COLOR -> ColorSheet(vm, batchLead, playhead.value, onDismiss = closeBatch)
            else -> AudioSheet(vm, batchLead, canDuck = false, onDismiss = closeBatch)
        }
    }
    if (state.showRelink && state.missingMedia.isNotEmpty()) {
        RelinkSheet(vm, state.missingMedia, onDismiss = { vm.showRelink(false) })
    }
    var showSubtitles by remember { mutableStateOf(false) }
    var showSubtitleTools by remember { mutableStateOf(false) }
    if (showSubtitleTools) SubtitleToolsSheet(vm, doc, playhead.value, onDismiss = { showSubtitleTools = false })
    val selectedCaption = doc.timeline.tracks.flatMap { it.clips }
        .firstOrNull { it.id == state.selectedClipId && Captions.isCaption(it) }
    if (showAutoCaptions) {
        AutoCaptionSheet(vm, onKeys = { aiStartTab = 1; showAi = true }, onDismiss = { showAutoCaptions = false }, clipIds = state.multiSelect.orEmpty().ifEmpty { audioClip?.let { setOf(it.id) }.orEmpty() },
            heardText = doc.timeline.tracks.flatMap { it.sortedClips }.filter(Captions::isCaption).take(12).joinToString(" ") { Captions.text(doc, it) })
    }
    if (showSubtitles) {
        SubtitlesMenu(
            hasCaptions = doc.timeline.tracks.any { t -> t.clips.any(Captions::isCaption) },
            onEditAll = { showSubtitles = false; captionPanel.showList(vm) },
            onAuto = { showSubtitles = false; showAutoCaptions = true },
            onTranslate = { showSubtitles = false; showAi = true },
            onImport = { showSubtitles = false; pickDocs.launch(MediaImporter.DOCUMENT_MIME_TYPES) },
            onAdd = {
                showSubtitles = false
                val before = vm.state.value.selectedClipId
                vm.addCaptionAtPlayhead()
                vm.state.value.selectedClipId?.takeIf { it != before }?.let { captionPanel.edit(vm, it) }
            },
            onExportSrt = { showSubtitles = false; saveCaptions("srt", doc.name) },
            onExportVtt = { showSubtitles = false; saveCaptions("vtt", doc.name) },
            onTools = { showSubtitles = false; showSubtitleTools = true },
            onDismiss = { showSubtitles = false },
        )
    }
    if (showFonts) FontLibrarySheet(vm, onDismiss = { showFonts = false })

    // Quick actions (P3-06b): a bubble over the timeline while a clip is selected, and the full list on
    // long-press or "More".
    var showMore by remember { mutableStateOf(false) }
    var showCopyMedia by remember { mutableStateOf(false) }
    if (showCopyMedia) CopyMediaSheet(vm, onDismiss = { showCopyMedia = false })
    var showElements by remember { mutableStateOf(false) }
    if (showElements) ElementsSheet(vm, onDismiss = { showElements = false })
    var showBrand by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadBrandKit() }
    if (showBrand) BrandSheet(vm, onAdded = {
        showBrand = false
        vm.state.value.selectedClipId?.let(textPanel::open)
    }, onDismiss = { showBrand = false })
    val copiedStyle by vm.copiedStyle.collectAsStateWithLifecycle()
    val pickReplaceVisual = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::replaceSelected) }
    val pickReplaceAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::replaceSelected) }
    val anyClip = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == state.selectedClipId }
    val anyTrack = anyClip?.let { c -> doc.timeline.tracks.firstOrNull { t -> t.clips.any { it.id == c.id } } }
    val quickUsage = remember { QuickUsage(context) }
    val adaptiveTools by vm.adaptiveTools.collectAsStateWithLifecycle()
    val focusMode by vm.focusMode.collectAsStateWithLifecycle()
    val selectionKind = when {
        selectedCaption != null -> "caption"
        titleClip != null -> "text"
        anyTrack?.kind == TrackKind.AUDIO -> "song"
        else -> "clip"
    }
    val editActions = buildList {
        when {
            selectedCaption != null -> {
                add(QuickAction("✎", "Edit") { captionPanel.edit(vm, selectedCaption.id) })
                add(QuickAction("☰", "List") { captionPanel.showList(vm) })
            }
            titleClip != null -> add(QuickAction("✎", "Edit") { textPanel.open(titleClip.id) })
            selectedMediaClip != null -> add(QuickAction("◐", "Adjust") { showAdjust = true })
        }
        add(QuickAction("◆", "Keyframe", vm::quickKeyframe))
        add(QuickAction("✂", "Split", vm::splitAtPlayhead))
        add(QuickAction("⧉", "Duplicate", vm::duplicateSelected))
        add(QuickAction("☑", "Select", vm::startMultiSelect))
        add(QuickAction("⌫", "Delete", vm::deleteSelected))
        add(QuickAction("⇤✕", "Delete left") { vm.trimSelectedToPlayhead(keepRight = true) })
        add(QuickAction("✕⇥", "Delete right") { vm.trimSelectedToPlayhead(keepRight = false) })
        if (selectedMediaClip != null && titleClip == null) {
            val audio = doc.mediaById(selectedMediaClip.mediaId)?.kind == MediaKind.AUDIO
            add(QuickAction("⇄", "Replace") {
                if (audio) pickReplaceAudio.launch(arrayOf("audio/*")) else pickReplaceVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            })
        }
    }
    val styleActions = buildList {
        if (titleClip != null) add(QuickAction("Aa", "Text style") { textPanel.open(titleClip.id) })
        if (anyClip != null && anyTrack != null && anyTrack.kind != TrackKind.VIDEO && anyTrack.kind != TrackKind.AUDIO && anyTrack.kind != TrackKind.SUBTITLE) {
            add(QuickAction("◎", "Track") {
                if (trackTarget() != null) showTrack = true
                else vm.say("Put the playhead on this layer, over a video clip, to track.")
            })
        }
        if (colorClip != null) {
            add(QuickAction("🎨", "Filters") { showColor = true })
            add(QuickAction("✨", "Effects") { showEffects = true })
            add(QuickAction("🎬", "Animate") { showAnim = true })
            add(QuickAction("◉", "Spot blur/zoom") { showSpot = true })
            if (canvasClip != null) add(QuickAction("▦", "Canvas") { showCanvas = true })
            add(QuickAction("◯", "Mask") { showMask = true })
            if (motionPhoto != null) add(QuickAction("🎞", "Motion") { showMotion = true })
            add(QuickAction("⌧", "Remove text") { showErase = true })
            add(QuickAction("✂", "Cutout & blend") { showCutout = true })
            add(QuickAction("☺", "Retouch face") { showRetouch = true })
            add(QuickAction("◎", "Cinematic focus") { showFocus = true })
        }
        if (keyClip != null) add(QuickAction("▩", "Green screen") { showKey = true })
        if (transitionClip != null) add(QuickAction("⧓", "Transition") { showTransition = true })
        if (selectedCaption == null && anyClip != null) {
            add(QuickAction("⎘", "Copy style", vm::copySelectedStyle))
            if (copiedStyle != null) add(QuickAction("📋", "Paste style", vm::pasteStyleToSelected))
        }
    }
    val videoActions = buildList {
        if (speedClip != null) add(QuickAction("⏩", "Speed") { showSpeed = true })
        if (selectedMediaClip != null && selectedMedia?.kind != MediaKind.IMAGE) {
            add(QuickAction("CC", "Captions") { showSubtitles = true })
        }
        if (audioClip != null) add(QuickAction("♫", "Volume") { showAudio = true })
        if (audioClip != null) add(QuickAction("♪", "Beats") { showBeats = true })
        if (polishClip != null) add(QuickAction("✨", "Polish") { showPolish = true })
        if (matchClip != null) add(QuickAction("⚡", "Scenes & match") { showMatch = true })
        if (audioClip != null) add(QuickAction("✧", "Clean audio") { vm.processClip(audioClip.id, ClipProcess.CLEAN_AUDIO) })
        if (audioClip != null) add(QuickAction("🗣", "Isolate voice") { vm.processClip(audioClip.id, ClipProcess.ISOLATE_VOICE) })
        if (audioClip != null) add(QuickAction("🔇", "Noise cancel") { vm.processClip(audioClip.id, ClipProcess.NOISE_CANCEL) })
        if (audioClip != null) add(QuickAction("🧠", "AI noise cancel") { vm.processClip(audioClip.id, ClipProcess.AI_NOISE_CANCEL) })
        if (audioClip != null) add(QuickAction("🌬", "Reduce wind") { vm.processClip(audioClip.id, ClipProcess.REMOVE_WIND) })
        if (audioClip != null) add(QuickAction("🤖", "Voice effects") { showVoiceFx = true })
        if (speedClip != null && colorClip != null) add(QuickAction("❄", "Freeze", vm::freezeFrame))
        val video = selectedMediaClip?.takeIf { c -> doc.mediaById(c.mediaId)?.kind == MediaKind.VIDEO }
        if (video != null) {
            add(QuickAction("⏪", "Reverse") { vm.processClip(video.id, ClipProcess.REVERSE) })
            add(QuickAction("≋", "Stabilize") { vm.processClip(video.id, ClipProcess.STABILIZE) })
            if (video.speed.factor < 1f) add(QuickAction("∿", "Smooth slow-mo") { vm.processClip(video.id, ClipProcess.SMOOTH_SLOWMO) })
        }
        if (selectedMediaClip != null && doc.mediaById(selectedMediaClip.mediaId)?.kind.let { it == MediaKind.VIDEO || it == MediaKind.IMAGE }) {
            add(QuickAction("⤢", "Upscale") { showUpscale = true })
        }
        if (selectedMediaClip != null && (anyTrack?.kind == TrackKind.VIDEO || anyTrack?.kind == TrackKind.OVERLAY) &&
            (doc.mediaById(selectedMediaClip.mediaId)?.audioSampleRate ?: 0) > 0
        ) add(QuickAction("⇣♪", "Split audio") { vm.splitAudio(selectedMediaClip.id) })
    }
    val arrangeActions = buildList {
        val main = anyTrack != null && anyTrack.id == doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id
        if (!main) {
            add(QuickAction("⤒", "Lane up") { vm.moveSelectedLane(up = true) })
            add(QuickAction("⤓", "Lane down") { vm.moveSelectedLane(up = false) })
            if (anyTrack?.kind == TrackKind.OVERLAY || anyTrack?.kind == TrackKind.TEXT) {
                add(QuickAction("⇈", "Bring to front") { vm.bringSelectedLane(toFront = true) })
                add(QuickAction("⇊", "Send to back") { vm.bringSelectedLane(toFront = false) })
            }
            if (selectedMediaClip != null) add(QuickAction("⚓", if (selectedMediaClip.anchorId != null) "Unlink" else "Link") { vm.toggleAnchor(selectedMediaClip.id) })
        }
        if (selectedMedia != null && selectedMedia.kind != MediaKind.IMAGE) {
            add(QuickAction("⇠", "Slip back") { vm.slipSelected(-5) })
            add(QuickAction("⇢", "Slip forward") { vm.slipSelected(5) })
        }
        add(QuickAction("◀", "Nudge left") { vm.nudgeSelected(-1) })
        add(QuickAction("▶", "Nudge right") { vm.nudgeSelected(1) })
        if (selectedCaption != null) {
            add(QuickAction("⤢", "Position to all") { vm.applyCaptionPlacementToAll(selectedCaption.id) })
            add(QuickAction("↺", "Reset position") { vm.setCaptionPlacement(selectedCaption.id, null) })
        }
        if (anyTrack != null) add(QuickAction(if (anyTrack.locked) "🔓" else "🔒", if (anyTrack.locked) "Unlock lane" else "Lock lane", vm::toggleSelectedLock))
        if (selectedMediaClip != null) add(QuickAction("🏷", "Tag") { showTag = true })
    }
    if (showMore && anyClip != null) {
        val name = when {
            selectedCaption != null -> "Caption"
            titleClip != null -> "Text: " + Titles.style(doc, titleClip).text.take(30)
            else -> selectedMediaClip?.let { doc.mediaById(it.mediaId)?.displayName } ?: "Clip"
        }
        QuickActionSheet(
            name,
            listOf("Edit" to editActions, "Style" to styleActions, "Video & audio" to videoActions, "Arrange" to arrangeActions)
                .map { (g, list) -> g to list.map { quickUsage.counted(selectionKind, it) } },
            onDismiss = { showMore = false },
        )
    }
    ExportStatusDialog(exportStatus, onCancel = vm::cancelExport, onDismiss = ExportManager::clear)

    val addMedia by rememberUpdatedState(onAddMedia)
    var timelineWidth by remember { mutableFloatStateOf(0f) }
    val actions = remember(vm) {
        object : TimelineActions {
            override fun seek(timeUs: Long) = vm.seekTo(timeUs)
            override fun setZoom(pxPerSecond: Float) = vm.setZoom(pxPerSecond)
            override fun addTrack(kind: TrackKind) = vm.addTrack(kind)
            override fun removeTrack(track: Track) = vm.removeTrack(track.id)
            override fun selectClips(track: Track?) = vm.selectClips(track?.id)
            override fun deletePicked() = vm.deletePicked()
            override fun addTo(track: Track) {
                when (track.kind) {
                    TrackKind.VIDEO -> addMedia()
                    TrackKind.OVERLAY -> {
                        vm.importTo(track.id)
                        pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                    TrackKind.AUDIO -> {
                        vm.importTo(track.id)
                        pickAudio.launch(arrayOf("audio/*"))
                    }
                    TrackKind.TEXT -> {
                        val before = vm.state.value.selectedClipId
                        vm.addTitle(trackId = track.id)
                        vm.state.value.selectedClipId?.takeIf { it != before }?.let(textPanel::open)
                    }
                    TrackKind.SUBTITLE -> {
                        val before = vm.state.value.selectedClipId
                        vm.addCaptionAtPlayhead(track.id)
                        vm.state.value.selectedClipId?.takeIf { it != before }?.let { captionPanel.edit(vm, it) }
                    }
                }
            }
            override fun select(clipId: String?) = vm.select(clipId)
            override fun moveToEdge(clipId: String, toEnd: Boolean) = vm.moveClipToEdge(clipId, toEnd)
            override fun more(clipId: String) { showMore = true }
            override fun edit(clipId: String) = editClip(clipId)
            override fun togglePlay() = vm.togglePlay()
            override fun snapshot(): ProjectDocument? = vm.state.value.document
            override fun previewEdit(edit: (Timeline) -> Timeline) = vm.previewEdit(edit)
            override fun commitDrag(before: ProjectDocument) = vm.commitDrag(before)
            override fun toggleLock(track: Track) = vm.edit { Edits.setTrackLocked(it, track.id, !track.locked) }
            override fun toggleMute(track: Track) = vm.edit { Edits.setTrackMuted(it, track.id, !track.muted) }
        }
    }

    val proMode by vm.proMode.collectAsStateWithLifecycle()
    // Landscape (P2-21b): preview and transport on the left, tools and timeline on the right.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // External monitor (P2-21b): offered when one is plugged in; the phone then keeps the tools.
    val externalDisplay = rememberExternalDisplay()
    // The preview swaps players when layers come or go, so follow the current one.
    val player by vm.preview.players.collectAsStateWithLifecycle()
    var useExternal by rememberSaveable { mutableStateOf(true) }
    val onExternal = externalDisplay != null && useExternal
    if (onExternal && externalDisplay != null) ExternalPreview(
        externalDisplay, player, state.exportSettings.frameAspect,
        onFailed = { useExternal = false },
    )
    // Height cap of the preview in portrait; the handle under it drags this (video grows, timeline shrinks).
    var previewMaxDp by rememberSaveable { mutableStateOf(420f) }
    val maxPreviewDp = LocalConfiguration.current.screenHeightDp * 0.62f
    var showEditorSettings by remember { mutableStateOf(false) }
    if (showEditorSettings) EditorSettingsDialog(vm, adaptiveTools, focusMode) { showEditorSettings = false }
    val focusHidden = rememberFocusHidden(focusMode, state.isPlaying, blocked = captionPanel.open || textClip != null)
    EditorFrame(landscape, focusHidden, left = {
        // Top bar: back, name, mode, undo, redo, export.
        Row(Modifier.fillMaxWidth().focusFade(focusHidden).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { captionPanel.close(vm); vm.close() }) { Text("‹ Back") }
            Text(doc.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Quick/Pro (P2-15): same project, simpler or full tool set.
            TextButton(onClick = { showEditorSettings = true }) { Text("⚙", fontSize = 16.sp) }
            TextButton(onClick = { vm.setProMode(!proMode) }) { Text(if (proMode) "Pro" else "Quick", fontSize = 12.sp) }
            TextButton(onClick = { captionPanel.commit(vm); textPanel.draft = null; vm.undo(); captionPanel.reload(vm) }, enabled = state.history?.canUndo == true) { Text("↶", fontSize = 20.sp) }
            TextButton(onClick = { captionPanel.commit(vm); textPanel.draft = null; vm.redo(); captionPanel.reload(vm) }, enabled = state.history?.canRedo == true) { Text("↷", fontSize = 20.sp) }
            Button(
                onClick = { captionPanel.commit(vm); showExport = true },
                enabled = doc.timeline.durationUs > 0 && exportStatus !is ExportManager.Status.Running,
            ) { Text("Export") }
        }

        // Preview: tap to play/pause; drag, pinch and rotate the selected clip or layer.
        val frameAspect = state.exportSettings.frameAspect
        var captionDrag by remember { mutableStateOf<CaptionDrag?>(null) }
        // The caption under the playhead is worked out by PreviewOverlays (it follows the playhead); gestures read it here.
        val activeRef = remember { ActiveCaptionRef() }
        var alignXs by remember { mutableStateOf<List<Float>>(emptyList()) }
        var alignYs by remember { mutableStateOf<List<Float>>(emptyList()) }
        val alignRenderer = remember { dev.itedit.core.media.CaptionRenderer() }
        fun titleBoxes(w: Int, h: Int, t: Long, except: String?) = titleLayersNow
            .filter { it.clipId.isNotEmpty() && it.clipId != except && it.isActive(t) }
            .map { dev.itedit.core.media.TitleRenderer.frameBounds(w, h, it, t, null).let { r -> androidx.compose.ui.geometry.Rect(r.left, r.top, r.right, r.bottom) } }
        val selectedCaptionId by rememberUpdatedState(selectedCaption?.id)
        // While a text or caption panel is open (keyboard up) the preview shrinks to its share, keeping its ratio,
        // so the panel and its text box always stay visible.
        val panelOpen = captionPanel.open || textClip != null
        Box(
            (if (landscape) Modifier.weight(1f).fillMaxWidth()
            else if (panelOpen) Modifier.weight(1f, fill = false).fillMaxWidth()
            else Modifier.fillMaxWidth()).then(if (showFrame) Modifier.background(Color(0xFF3A3A3A)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
        Box(
            (if (landscape) Modifier.aspectRatio(frameAspect) else Modifier.heightIn(max = previewMaxDp.coerceIn(160f, maxPreviewDp).dp).aspectRatio(frameAspect, matchHeightConstraintsFirst = true))
                .background(Color.Black)
                .layerGestures(vm, { gestureClip }, playheadNow, onTap = {
                    val now = System.currentTimeMillis()
                    if (now - TitleTap.at > 80) {
                        if (textPanel.open || captionPanel.open) {
                            // A tap outside the object closes the editor and brings the timeline back.
                            textPanel.close(); captionPanel.close(vm); vm.select(null)
                        } else if (gestureClip != null && now - lastPreviewTap < 350) {
                            vm.togglePlay() // undo the first tap's play/pause
                            editClip(gestureClip!!.id)
                        } else vm.togglePlay()
                    }
                    lastPreviewTap = now
                }, onGuide = { rotationGuide = it },
                    selfHalf = { w, h, t ->
                        titleLayersNow.firstOrNull { it.clipId == gestureClip?.id }?.let {
                            val r = dev.itedit.core.media.TitleRenderer.frameBounds(w, h, it, t, null)
                            androidx.compose.ui.geometry.Offset(r.width() / 2f, r.height() / 2f)
                        }
                    },
                    others = { w, h, t ->
                        if (titleLayersNow.none { it.clipId == gestureClip?.id }) emptyList()
                        else titleBoxes(w, h, t, gestureClip?.id) + listOfNotNull(activeRef.value?.let { captionFraction(alignRenderer, it, w, h, t) })
                    },
                    onAlign = { xs, ys -> alignXs = xs; alignYs = ys })
                .titleGestures(
                    layers = { titleLayersNow }, playhead = playheadNow, selectedId = { gestureClip?.id },
                    onSelect = vm::select, onEdit = editClip,
                )
                .captionGestures(
                    caption = { activeRef.value }, playhead = playheadNow, selected = { selectedCaptionId != null && selectedCaptionId == activeRef.value?.clipId },
                    onSelect = vm::select, onEdit = editClip, onMore = { showMore = true },
                    onDrag = { captionDrag = it }, onCommit = { vm.setCaptionPlacement(it.clipId, it.placement) },
                    onGuide = { rotationGuide = it },
                    others = { w, h, t -> titleBoxes(w, h, t, null) },
                    onAlign = { xs, ys -> alignXs = xs; alignYs = ys },
                )
                .cornerGestures(vm, { doc }, { gestureClip }, playheadNow, onEdit = editClip, onMore = { showMore = true }),
            contentAlignment = Alignment.Center,
        ) {
            if (onExternal) {
                Text("Playing on external display", color = Color.White)
            } else {
                // Re-create the surface when the panel opens or closes: a stale surface size left the video
                // drawn at its old size, shifted to one side, after pressing Done.
                key(panelOpen, landscape) { PlayerSurface(player = player, modifier = Modifier.fillMaxSize()) }
            }
            PreviewOverlays(
                playhead, doc, textPanel.previewDoc(doc, state.exportSettings.frameAspect), vm, selectedMediaClip,
                selectedCaption?.id, captionPanel.override, captionDrag, activeRef,
                loopId = textPanel.clipId.takeIf { !state.isPlaying },
            )
            if (doc.timeline.durationUs == 0L) Text("Add media to start", color = Color.White)
            if (showFrame) {
                val (ew, eh) = state.exportSettings.size
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val w = 3.dp.toPx()
                    drawRect(Color(0xFFFFC107), androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                        androidx.compose.ui.geometry.Size(size.width - w, size.height - w), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                }
                Text(
                    "Export $ew×$eh", color = Color.Black, fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .background(Color(0xFFFFC107), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                "▢", color = if (showFrame) Color.Black else Color.White, fontSize = 16.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                    .background(if (showFrame) Color(0xFFFFC107) else Color.Black.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                    .clickable { showFrame = !showFrame }.padding(horizontal = 8.dp, vertical = 4.dp)
                    .semantics { contentDescription = "Show export frame" },
            )
            if (motionPhoto != null) {
                // Photo selected: make Motion impossible to miss.
                val moving = colorClip?.let { it.kenBurns != null || it.parallax != null || it.subjectZoom != null } == true
                Button(
                    onClick = { showMotion = true },
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) { Text(if (moving) "🎞 Motion on" else "🎞 Motion", fontSize = 12.sp) }
            }
            if (rotationGuide != GUIDE_NONE) {
                // Dotted horizontal + vertical guides while twisting; bright amber once locked to 0/90/180/270 degrees.
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                    val amber = Color(0xFFFFC107)
                    val dim = Color.White.copy(alpha = 0.6f)
                    val snapped = rotationGuide == GUIDE_SNAPPED
                    val mid = androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)
                    drawLine(if (snapped) amber else dim, androidx.compose.ui.geometry.Offset(0f, mid.y), androidx.compose.ui.geometry.Offset(size.width, mid.y), 3f, pathEffect = dash)
                    drawLine(if (snapped) amber else dim, androidx.compose.ui.geometry.Offset(mid.x, 0f), androidx.compose.ui.geometry.Offset(mid.x, size.height), 3f, pathEffect = dash)
                    for (fx in alignXs) drawLine(amber, androidx.compose.ui.geometry.Offset(fx * size.width, 0f), androidx.compose.ui.geometry.Offset(fx * size.width, size.height), 3f, pathEffect = dash)
                    for (fy in alignYs) drawLine(amber, androidx.compose.ui.geometry.Offset(0f, fy * size.height), androidx.compose.ui.geometry.Offset(size.width, fy * size.height), 3f, pathEffect = dash)
                }
            }
        }
        }

        if (!landscape) {
            // Drag handle: pull down to make the video bigger, up to give the timeline room.
            val density = LocalDensity.current
            Box(
                Modifier.fillMaxWidth().height(22.dp).pointerInput(Unit) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        previewMaxDp = (previewMaxDp + dy / density.density).coerceIn(160f, maxPreviewDp)
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(72.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)))
            }
        }

        // Transport: timecode, frame step, play, ripple toggle.
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TimeReadout(playhead, doc.timeline.durationUs)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.stepFrames(-1) }) { Text("◀|") }
            TextButton(onClick = vm::togglePlay) { Text(if (state.isPlaying) "❚❚" else "▶", fontSize = 18.sp) }
            TextButton(onClick = { vm.stepFrames(1) }) { Text("|▶") }
            Spacer(Modifier.weight(1f))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (doc.timeline.durationUs > 0) ToolPill("🖼 Cover", { showCover = true }, selected = doc.cover != null)
                RatioMenu(state.exportSettings.aspect, state.exportSettings.originalW > 0) { vm.setExportSettings(state.exportSettings.copy(aspect = it)) }
                if (externalDisplay != null) ToolPill("📺 TV", { useExternal = !useExternal }, selected = useExternal)
            }
        }
    }, right = {
        // Smart timeline (P2-17): fit, markers, snapping and how new media lands on the main track (Pro only).
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolPill("Fit", { vm.fitToWidth(timelineWidth) }, enabled = doc.timeline.durationUs > 0) {
                Icon(TrackIcons.Fit, contentDescription = null, Modifier.size(16.dp))
            }
            if (proMode) {
                ToolPill("Snap", { vm.edit { Edits.setSnap(it, !it.snapEnabled) } }, selected = doc.timeline.snapEnabled)
                ToolPill("Add: ${doc.timeline.editMode.label}", {
                    vm.edit { Edits.setEditMode(it, EditMode.entries[(it.editMode.ordinal + 1) % EditMode.entries.size]) }
                })
                ToolPill("◀", { vm.jumpToMarker(forward = false) })
                ToolPill("⚑ Marker", vm::toggleMarker)
                ToolPill("▶", { vm.jumpToMarker(forward = true) })
                val waveOf = { c: Clip -> (state.playable ?: doc).mediaById(c.mediaId)?.takeIf { it.audioSampleRate > 0 }?.let(waveforms::get) }
                ToolPill("⇤ Sound", { vm.jumpToSound(false, waveOf) })
                ToolPill("Sound ⇥", { vm.jumpToSound(true, waveOf) })
                ToolPill("Ripple", { vm.edit { Edits.setRipple(it, !it.rippleEnabled) } }, selected = doc.timeline.rippleEnabled)
                ToolPill("🔗 Link", vm::toggleLinkSelected, selected = state.selectedClipId?.let { id -> runCatching { doc.timeline.findClip(id).second.linkId != null }.getOrNull() } == true, enabled = state.selectedClipId != null)
            }
        }

        // Caption/text editing: in portrait the panel and the timeline share the space, split by a draggable handle, so
        // the playhead and other clips stay reachable while the options are open (scroll the options for the rest).
        val panelUp = captionPanel.open || textClip != null
        val panelContent: @Composable (Modifier) -> Unit = { m ->
            if (captionPanel.open) CaptionPanel(vm, doc, playhead.value, captionPanel, onPickFont = { showFonts = true }, modifier = m)
            else if (textClip != null) TextPanel(vm, doc, textClip, textPanel, onPickFont = { showFonts = true }, modifier = m)
        }
        val timelineBox: @Composable (Modifier) -> Unit = { boxModifier ->
            Box(boxModifier.fillMaxWidth()) {
            TimelineView(
                doc = state.playable ?: doc,
                playheadUs = playheadNow,
                pxPerSecond = state.pxPerSecond,
                selectedClipId = state.selectedClipId,
                multiSelected = state.multiSelect,
                thumbnails = thumbnails,
                waveforms = waveforms,
                thumbnailVersion = { thumbVersion },
                actions = actions,
                onWidth = { timelineWidth = it },
                modifier = Modifier.fillMaxSize(),
            )
            val picked = state.multiSelect
            val (bubbleActions, suggested) = quickUsage.order(
                        kind = selectionKind,
                        starters = when (selectionKind) {
                            "caption" -> listOf("Edit", "List", "Position to all")
                            "text" -> listOf("Edit", "Text style", "Animate")
                            "song" -> listOf("Volume", "Beats", "Clean audio")
                            else -> listOf("Adjust", "Split", "Speed")
                        },
                        adaptive = adaptiveTools,
                        defaults = editActions.take(if (selectedCaption != null) 2 else 1) + listOfNotNull(
                            if (motionPhoto != null) QuickAction("🎞", "Motion") { showMotion = true } else null,
                            QuickAction("◆", "Keyframe", vm::quickKeyframe),
                            QuickAction("✂", "Split", vm::splitAtPlayhead),
                            QuickAction("⧉", "Duplicate", vm::duplicateSelected),
                        ),
                        extras = styleActions + videoActions + editActions + arrangeActions,
                        pinned = listOf(
                            QuickAction("⌫", "Delete", vm::deleteSelected),
                            QuickAction("☑", "Select", vm::startMultiSelect),
                            QuickAction("⋯", "More") { showMore = true },
                        ),
                    )
            if (anyClip != null && picked == null) {
                QuickBubble(bubbleActions, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), suggested)
            }
            if (picked != null) {
                MultiSelectBar(
                    count = picked.size,
                    actions = ((
                        // One picked video/photo/audio clip gets its full clip tools (Split, Speed, Filters...), as on a tap.
                        if (anyClip != null) bubbleActions.filter { it.label !in setOf("Select", "Delete", "More", "Duplicate") }
                        else if (picked.size > 1 && picked.all { id -> doc.timeline.tracks.any { t -> t.kind != TrackKind.SUBTITLE && t.clips.any { it.id == id } } }) listOf(
                            QuickAction("✂", "Split", vm::splitMulti),
                            QuickAction("⏩", "Speed") { batchTool = PresetPart.SPEED; vm.say("Speed applies to all ${picked.size} selected clips when you close") },
                            QuickAction("🎨", "Filters") { batchTool = PresetPart.COLOR; vm.say("Filters apply to all ${picked.size} selected clips when you close") },
                            QuickAction("♫", "Volume") { batchTool = PresetPart.AUDIO; vm.say("Volume applies to all ${picked.size} selected clips when you close") },
                        )
                        else emptyList()
                    ) + listOf(
                        QuickAction("CC", "Captions") { showSubtitles = true },
                        QuickAction("⛓", "Link/Unlink", vm::linkMulti),
                        QuickAction("⧉", "Duplicate", vm::duplicateMulti),
                        QuickAction("📋", "Paste style", vm::pasteStyleToMulti),
                        QuickAction("⌫", "Delete", vm::deleteMulti),
                    )).distinctBy { it.label },
                    onAll = vm::selectAllInLane,
                    onAllCaptions = { vm.selectAllMulti(setOf(TrackKind.SUBTITLE)) },
                    onDone = vm::endMultiSelect,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                )
            } else if (anyClip == null && doc.timeline.tracks.any { it.clips.isNotEmpty() }) {
                // A dark pill so the label stays readable over the video lane's thumbnails.
                TextButton(
                    onClick = vm::startMultiSelect,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = Color.Black.copy(alpha = 0.7f)),
                ) { Text("☑ Select") }
            }
            }
        }
        if (panelUp && !landscape) {
            var splitH by remember { mutableIntStateOf(1) }
            var panelFrac by rememberSaveable { mutableStateOf(0.55f) }
            Column(Modifier.weight(1f).fillMaxWidth().onSizeChanged { splitH = it.height.coerceAtLeast(1) }) {
                panelContent(Modifier.weight(panelFrac).fillMaxWidth())
                Box(
                    Modifier.fillMaxWidth().height(22.dp).pointerInput(Unit) {
                        detectVerticalDragGestures { change, dy ->
                            change.consume()
                            panelFrac = (panelFrac + dy / splitH).coerceIn(0.2f, 0.85f)
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.width(72.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)))
                }
                timelineBox(Modifier.weight(1f - panelFrac))
            }
        } else if (panelUp) {
            panelContent(Modifier.weight(1f).fillMaxWidth())
        } else {
            timelineBox(Modifier.weight(1f))

            ToolRail(
                clipSelected = state.selectedClipId != null,
                onAddMedia = onAddMedia,
                onAddFiles = { pickDocs.launch(MediaImporter.DOCUMENT_MIME_TYPES) },
                onVoiceover = { showVoiceover = true },
                onTts = { showTts = true },
                onMusic = { showMusic = true },
                onStock = { showStock = true },
                onAddOverlay = {
                    pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onFonts = { showFonts = true },
                missingCount = state.missingMedia.size,
                onMissing = { vm.showRelink(true) },
                onCollect = { showCopyMedia = true },
                onArchive = { saveArchive.launch("${doc.name}.itedit.zip") },
                onAi = { showAi = true },
                onSubtitles = { showSubtitles = true },
                captionSelected = selectedCaption != null,
                onEditCaption = { selectedCaption?.let { captionPanel.edit(vm, it.id) } },
                onAdjust = { showAdjust = true },
                colorAvailable = colorClip != null,
                titleSelected = titleClip != null,
                onEditTitle = { titleClip?.let { textPanel.open(it.id) } },
                onElements = { showElements = true },
                onBrand = { showBrand = true },
                logoSelected = titleClip?.let { Titles.style(doc, it).isLogo } == true,
                onAddTitle = {
                    val before = vm.state.value.selectedClipId
                    vm.addTitle()
                    vm.state.value.selectedClipId?.takeIf { it != before }?.let(textPanel::open)
                },
                onColor = { showColor = true },
                onEffects = { showEffects = true },
                onMask = { showMask = true },
                onErase = { showErase = true },
                onTag = { showTag = true },
                onFreeze = vm::freezeFrame,
                anchorState = selectedMediaClip?.let { c ->
                    val onMain = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.clips?.any { it.id == c.id } == true
                    if (onMain) null else c.anchorId != null
                },
                onAnchor = { selectedMediaClip?.let { vm.toggleAnchor(it.id) } },
                splitAvailable = selectedMediaClip?.let { c ->
                    val track = doc.timeline.tracks.firstOrNull { t -> t.clips.any { it.id == c.id } }
                    (track?.kind == TrackKind.VIDEO || track?.kind == TrackKind.OVERLAY) &&
                        (doc.mediaById(c.mediaId)?.audioSampleRate ?: 0) > 0 && c.props.volume != Animated.ZERO
                } == true,
                onSplitAudio = { selectedMediaClip?.let { vm.splitAudio(it.id) } },
                videoClip = selectedMediaClip?.let { c -> doc.mediaById(c.mediaId)?.kind == MediaKind.VIDEO } == true,
                slowClip = (selectedMediaClip?.speed?.factor ?: 1f) < 1f,
                onProcess = { p -> selectedMediaClip?.let { vm.processClip(it.id, p) } },
                onVoiceFx = { showVoiceFx = true },
                pro = proMode,
                onPro = { vm.setProMode(true) },
                keyAvailable = keyClip != null,
                onKey = { showKey = true },
                transitionAvailable = transitionClip != null,
                onTransition = { showTransition = true },
                speedAvailable = speedClip != null,
                onSpeed = { showSpeed = true },
                audioAvailable = audioClip != null,
                onAudio = { showAudio = true },
                onMixer = { showMixer = true },
                onBeats = { showBeats = true },
                canvasAvailable = canvasClip != null,
                onCanvas = { showCanvas = true },
                motionAvailable = motionPhoto != null,
                onMotion = { showMotion = true },
                onScopes = { showScopes = true },
                onSplit = vm::splitAtPlayhead,
                onDuplicate = vm::duplicateSelected,
                onNudge = vm::nudgeSelected,
                onDelete = vm::deleteSelected,
                onDeselect = { vm.select(null) },
            )
        }
    })
}

/** Portrait: one column. Landscape: two columns side by side, each filling the height. */
@Composable
private fun EditorFrame(landscape: Boolean, focusHidden: Boolean, left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    if (landscape) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight(), content = left)
            Column(Modifier.weight(1f).fillMaxHeight().focusFade(focusHidden), content = right)
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            left()
            Column(Modifier.weight(1f).fillMaxWidth().focusFade(focusHidden), content = right)
        }
    }
}

/** Two-level bottom rail (docs/UX.md): add tools, or clip tools when a clip is selected. */
@Composable
private fun ToolRail(
    clipSelected: Boolean,
    onAddMedia: () -> Unit,
    onAddFiles: () -> Unit,
    onVoiceover: () -> Unit,
    onTts: () -> Unit,
    onMusic: () -> Unit,
    onStock: () -> Unit,
    onAddOverlay: () -> Unit,
    onFonts: () -> Unit,
    missingCount: Int,
    onMissing: () -> Unit,
    onCollect: () -> Unit,
    onArchive: () -> Unit,
    onAi: () -> Unit,
    onSubtitles: () -> Unit,
    captionSelected: Boolean,
    onEditCaption: () -> Unit,
    onAdjust: () -> Unit,
    titleSelected: Boolean,
    onEditTitle: () -> Unit,
    onAddTitle: () -> Unit,
    onElements: () -> Unit,
    onBrand: () -> Unit,
    logoSelected: Boolean,
    colorAvailable: Boolean,
    onColor: () -> Unit,
    onEffects: () -> Unit,
    onMask: () -> Unit,
    onErase: () -> Unit,
    onTag: () -> Unit,
    onFreeze: () -> Unit,
    pro: Boolean,
    onPro: () -> Unit,
    /** null: not a layer; true: linked to a main clip. */
    anchorState: Boolean?,
    onAnchor: () -> Unit,
    splitAvailable: Boolean,
    onSplitAudio: () -> Unit,
    videoClip: Boolean,
    slowClip: Boolean,
    onProcess: (ClipProcess) -> Unit,
    onVoiceFx: () -> Unit,
    keyAvailable: Boolean,
    onKey: () -> Unit,
    transitionAvailable: Boolean,
    onTransition: () -> Unit,
    speedAvailable: Boolean,
    onSpeed: () -> Unit,
    audioAvailable: Boolean,
    onAudio: () -> Unit,
    onMixer: () -> Unit,
    onBeats: () -> Unit,
    canvasAvailable: Boolean,
    onCanvas: () -> Unit,
    motionAvailable: Boolean,
    onMotion: () -> Unit,
    onScopes: () -> Unit,
    onSplit: () -> Unit,
    onDuplicate: () -> Unit,
    onNudge: (Int) -> Unit,
    onDelete: () -> Unit,
    onDeselect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(78.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (clipSelected) {
            // Every tool for this clip, no expander. Split, Duplicate and Delete live in the yellow bubble.
            RailItem("‹", "Back", onDeselect)
            if (captionSelected) RailItem("✎", "Edit caption", onEditCaption) else RailItem("◐", "Adjust", onAdjust)
            if (titleSelected) RailItem(if (logoSelected) "★" else "T", if (logoSelected) "Edit logo" else "Edit text", onEditTitle)
            if (motionAvailable) RailItem("🎞", "Motion", onMotion)
            if (speedAvailable) RailItem("⏩", "Speed", onSpeed)
            if (colorAvailable) RailItem("🎨", "Filters", onColor)
            if (colorAvailable) RailItem("✨", "Effects", onEffects)
            if (transitionAvailable) RailItem("⧓", "Transition", onTransition)
            if (audioAvailable) RailItem("♫", "Audio", onAudio)
            run {
                if (canvasAvailable) RailItem("▦", "Canvas", onCanvas)
                if (colorAvailable) RailItem("⌧", "Remove text", onErase)
                if (audioAvailable) RailItem("♪", "Beats", onBeats)
                if (audioAvailable) RailItem("✧", "Clean audio", { onProcess(ClipProcess.CLEAN_AUDIO) })
                if (audioAvailable) RailItem("🗣", "Isolate voice", { onProcess(ClipProcess.ISOLATE_VOICE) })
                if (audioAvailable) RailItem("🔇", "Noise cancel", { onProcess(ClipProcess.NOISE_CANCEL) })
                if (audioAvailable) RailItem("🧠", "AI noise cancel", { onProcess(ClipProcess.AI_NOISE_CANCEL) })
                if (audioAvailable) RailItem("🌬", "Reduce wind", { onProcess(ClipProcess.REMOVE_WIND) })
                if (audioAvailable) RailItem("🤖", "Voice effects", onVoiceFx)
                if (splitAvailable) RailItem("⇣♪", "Split audio", onSplitAudio)
                if (pro) {
                    if (colorAvailable) RailItem("◯", "Mask", onMask)
                    if (keyAvailable) RailItem("▩", "Green screen", onKey)
                    if (speedAvailable && colorAvailable) RailItem("❄", "Freeze", onFreeze)
                    if (videoClip) RailItem("⏪", "Reverse", { onProcess(ClipProcess.REVERSE) })
                    if (videoClip) RailItem("≋", "Stabilize", { onProcess(ClipProcess.STABILIZE) })
                    if (videoClip && slowClip) RailItem("∿", "Smooth slow-mo", { onProcess(ClipProcess.SMOOTH_SLOWMO) })
                    RailItem("🏷", "Tag", onTag)
                    anchorState?.let { RailItem("⚓", if (it) "Unlink" else "Link", onAnchor) }
                    RailItem("◀", "Nudge", { onNudge(-1) })
                    RailItem("▶", "Nudge", { onNudge(1) })
                }
                if (!pro) RailItem("⋯", "More (Pro)", onPro)
            }
        } else {
            RailItem("＋", "Media", onAddMedia)
            RailItem("T", "Text", onAddTitle)
            RailItem("◆", "Elements", onElements)
            RailItem("★", "Logo", onBrand)
            RailItem("▣", "Overlay", onAddOverlay)
            RailItem("♪", "Audio", onAddFiles)
            RailItem("🎵", "Music & SFX", onMusic)
            RailItem("🎞", "Stock clips", onStock)
            RailItem("🎙", "Voiceover", onVoiceover)
            RailItem("🗨", "Text to speech", onTts)
            if (pro) RailItem("🎚", "Mixer", onMixer)
            if (pro) RailItem("📊", "Scopes", onScopes)
            RailItem("CC", "Captions", onSubtitles)
            RailItem("✦", "AI", onAi)
            RailItem("Aa", "Fonts", onFonts)
            if (missingCount > 0) RailItem("⚠", "$missingCount missing", onMissing)
            RailItem("⇩", "Copy media", onCollect)
            RailItem("📦", "Archive", onArchive)
        }
    }
}

@Composable
private fun RailItem(glyph: String, label: String, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.pressScale(source).width(72.dp)
            .clickable(source, androidx.compose.foundation.LocalIndication.current, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ToolGlyph(glyph, label, 28.dp)
        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/**
 * Every running long job with its percentage, pinned to the top of the screen: the busy step (import, archive,
 * copy media), clip processing (clean audio, reverse, stabilize...) and auto captions.
 */
@Composable
private fun JobStrip(state: EditorUiState, modifier: Modifier = Modifier) {
    val clipJob by ClipJobs.status.collectAsStateWithLifecycle()
    val captions by AutoCaptions.status.collectAsStateWithLifecycle()
    val lines = buildList {
        if (state.busy) add((state.busyLabel ?: "Working") to state.busyPercent.takeIf { it >= 0 })
        (clipJob as? ClipJobs.Status.Running)?.let { add(it.process.label to it.percent) }
        (captions as? AutoCaptions.Status.Running)?.let { add("Auto captions: ${it.stage}" to it.percent.takeIf { p -> p > 0 }) }
    }
    if (lines.isEmpty()) return
    Column(
        modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        lines.forEach { (label, percent) -> ProgressLine(label, percent) }
    }
}

internal fun formatTime(us: Long): String {
    val totalMs = us / 1_000
    val m = totalMs / 60_000
    val s = (totalMs / 1_000) % 60
    val cs = (totalMs % 1_000) / 10
    return "%d:%02d.%02d".format(m, s, cs)
}

/** Set by [PreviewOverlays] on each frame; read by the preview gestures when a touch lands. */
private class ActiveCaptionRef { var value: ActiveCaption? = null }

/** The preview's overlays. They follow the playhead, so they read it here and the editor around them doesn't recompose. */
@Composable
private fun PreviewOverlays(
    playhead: State<Long>,
    doc: ProjectDocument,
    titleDoc: ProjectDocument,
    vm: EditorViewModel,
    selectedClip: Clip?,
    selectedCaptionId: String?,
    override: CaptionOverride?,
    drag: CaptionDrag?,
    activeRef: ActiveCaptionRef,
    loopId: String? = null,
) {
    val at = playhead.value
    val active = rememberActiveCaption(doc, at, vm.fonts, override, drag)
    SideEffect { activeRef.value = active }
    TitlePreview(titleDoc, at, vm.fonts, vm.brand, vm.elements, Modifier.fillMaxSize(), settledId = selectedClip?.id, loopId = loopId)
    CaptionOverlay(doc, at, vm.fonts, Modifier.fillMaxSize(), override = override, drag = drag)
    CaptionHandlesOverlay(active, at, selectedCaptionId == active?.clipId, Modifier.fillMaxSize())
    ClipSelectionOverlay(doc, selectedClip, at, Modifier.fillMaxSize())
}

/** Timecode; the only transport text that follows the playhead. */
@Composable
private fun TimeReadout(playhead: State<Long>, durationUs: Long) {
    Text(
        "${formatTime(playhead.value)} / ${formatTime(durationUs)}",
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
    )
}
