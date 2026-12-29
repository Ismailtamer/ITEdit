package dev.itedit.feature.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.project.CaptionBatch
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.SpeakerLook
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.TextFx
import dev.itedit.core.project.WordFx
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.project.TitleStyle
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Track
import kotlin.math.roundToInt

/** What the preview overlay shows instead of the saved caption while that caption is being edited. */
internal data class CaptionOverride(val clipId: String, val text: String, val positionY: Float?)

/**
 * State of the caption panel, which replaces the timeline while open so the preview stays visible above it.
 * Typing is kept as a draft (shown live on the preview) and saved as one undo step when leaving the caption.
 */
@Stable
internal class CaptionPanelState {
    var open by mutableStateOf(false)
        private set
    var editingId by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf(TextFieldValue(""))
    var dragPositionY by mutableStateOf<Float?>(null)
    var selected by mutableStateOf<Set<String>>(emptySet())
    /** Saving the draft also rewrites every caption that said the same before (one-shot, cleared on save). */
    var applyToAll by mutableStateOf(false)

    val override: CaptionOverride? get() = editingId?.let { CaptionOverride(it, draft.text, dragPositionY) }

    /** Save typing now (before leaving, exporting, undo/redo or going to the background). */
    fun commit(vm: EditorViewModel) = saveDraft(vm)

    /** After undo/redo: show the caption's text as it now is, or go back to the list if it is gone. */
    fun reload(vm: EditorViewModel) {
        val id = editingId ?: return
        val doc = vm.state.value.document
        val clip = doc?.let { findCaption(it, id) }
        if (doc == null || clip == null) {
            editingId = null
            applyToAll = false
        } else {
            val text = Captions.text(doc, clip)
            draft = TextFieldValue(text, TextRange(draft.selection.start.coerceAtMost(text.length)))
        }
    }

    fun showList(vm: EditorViewModel) {
        saveDraft(vm)
        editingId = null
        open = true
    }

    /** Edit one caption: load its text, pause, and park the playhead on it so the preview shows it. */
    fun edit(vm: EditorViewModel, clipId: String) {
        saveDraft(vm)
        load(vm, clipId)
    }

    fun close(vm: EditorViewModel) {
        saveDraft(vm)
        editingId = null
        selected = emptySet()
        open = false
    }

    /** Run a structural edit on the caption being edited, then keep editing whatever caption now covers its start. */
    fun restructure(vm: EditorViewModel, clip: Clip, change: (ProjectDocument, () -> String) -> ProjectDocument) {
        saveDraft(vm)
        editingId = null
        vm.editCaptions(change)
        val doc = vm.state.value.document ?: return
        val trackId = trackOf(doc, clip.id)?.id ?: Captions.primaryTrack(doc)?.id
        captionsOf(doc, trackId).firstOrNull { clip.startUs in it }?.let { load(vm, it.id) }
    }

    fun deleteEditing(vm: EditorViewModel, clip: Clip) {
        editingId = null
        applyToAll = false
        vm.editCaptions { d, _ -> CaptionBatch.delete(d, listOf(clip.id)) }
    }

    private fun load(vm: EditorViewModel, clipId: String) {
        applyToAll = false
        val doc = vm.state.value.document ?: return
        val clip = findCaption(doc, clipId) ?: return
        val text = Captions.text(doc, clip)
        draft = TextFieldValue(text, TextRange(text.length))
        editingId = clipId
        open = true
        vm.preview.pause()
        vm.select(clipId)
        vm.seekTo(clip.startUs)
    }

    private fun saveDraft(vm: EditorViewModel) {
        val id = editingId ?: return
        val doc = vm.state.value.document ?: return
        val clip = findCaption(doc, id) ?: return
        val all = applyToAll
        applyToAll = false
        if (draft.text == Captions.text(doc, clip)) return
        if (all) vm.editCaptions { d, newId -> CaptionBatch.setText(d, id, draft.text, applyToAll = true, newId = newId) }
        else vm.setCaptionText(id, draft.text)
    }
}

/** Captions of one track in time order; the primary subtitle track when [trackId] is null. */
internal fun captionsOf(doc: ProjectDocument, trackId: String? = null): List<Clip> {
    val track = trackId?.let { id -> doc.timeline.tracks.firstOrNull { it.id == id } } ?: Captions.primaryTrack(doc)
    return track?.sortedClips.orEmpty().filter(Captions::isCaption)
}

private fun trackOf(doc: ProjectDocument, clipId: String): Track? =
    doc.timeline.tracks.firstOrNull { t -> t.clips.any { it.id == clipId } }

private fun findCaption(doc: ProjectDocument, clipId: String): Clip? =
    doc.timeline.tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == clipId && Captions.isCaption(it) } }

/** Caption list with multi-select batch tools, or the single-caption editor. */
@Composable
internal fun CaptionPanel(
    vm: EditorViewModel,
    doc: ProjectDocument,
    playheadUs: Long,
    panel: CaptionPanelState,
    onPickFont: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val editing = panel.editingId?.let { findCaption(doc, it) }
    Box(modifier.imePadding()) {
        if (editing != null) {
            BackHandler { panel.showList(vm) }
            CaptionEdit(vm, doc, editing, playheadUs, panel, onPickFont)
        } else {
            BackHandler { panel.close(vm) }
            CaptionList(vm, doc, playheadUs, panel)
        }
    }
}

@Composable
private fun CaptionList(vm: EditorViewModel, doc: ProjectDocument, playheadUs: Long, panel: CaptionPanelState) {
    val cues = captionsOf(doc)
    val sel = panel.selected.intersect(cues.mapTo(HashSet()) { it.id })
    val half = CaptionBatch.framesIn(doc.timeline.frameRate, SHIFT_SECONDS)
    val speakers = Captions.speakers(doc)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var assigning by rememberSaveable { mutableStateOf(false) }
    var inlineId by rememberSaveable { mutableStateOf<String?>(null) }
    var inlineText by rememberSaveable { mutableStateOf("") }
    var inlineAll by rememberSaveable { mutableStateOf(false) }
    if (renaming) SpeakersDialog(vm, doc) { renaming = false }
    if (assigning) {
        AssignSpeakerDialog(speakers, onDismiss = { assigning = false }) { who ->
            assigning = false
            vm.editCaptions { d, id -> Captions.setSpeaker(d, sel, who, id) }
        }
    }
    fun batch(clearSelection: Boolean, change: (ProjectDocument, () -> String) -> ProjectDocument) {
        vm.editCaptions(change)
        if (clearSelection) panel.selected = emptySet()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Captions (${cues.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp).weight(1f))
            TextButton(onClick = { panel.selected = if (sel.size == cues.size) emptySet() else cues.mapTo(HashSet()) { it.id } }) {
                Text(if (sel.size == cues.size && cues.isNotEmpty()) "Clear" else "Select all")
            }
            TextButton(onClick = {
                val before = vm.state.value.selectedClipId
                vm.addCaptionAtPlayhead()
                vm.state.value.selectedClipId?.takeIf { it != before }?.let { panel.edit(vm, it) }
            }) { Text("＋ Add") }
            if (speakers.isNotEmpty()) TextButton(onClick = { renaming = true }) { Text("Speakers") }
            TextButton(onClick = { panel.close(vm) }) { Text("Close") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val any = sel.isNotEmpty()
            OutlinedButton(onClick = { batch(true) { d, _ -> CaptionBatch.mergeUp(d, sel) } }, enabled = any) { Text("Merge ↑") }
            OutlinedButton(onClick = { batch(true) { d, _ -> CaptionBatch.mergeDown(d, sel) } }, enabled = any) { Text("Merge ↓") }
            OutlinedButton(onClick = { batch(true) { d, id -> CaptionBatch.splitInHalf(d, sel, id) } }, enabled = any) { Text("Split") }
            OutlinedButton(onClick = { batch(false) { d, _ -> CaptionBatch.shift(d, sel, -half) } }, enabled = any) { Text("−0.5s") }
            OutlinedButton(onClick = { batch(false) { d, _ -> CaptionBatch.shift(d, sel, -1) } }, enabled = any) { Text("−1f") }
            OutlinedButton(onClick = { batch(false) { d, _ -> CaptionBatch.shift(d, sel, 1) } }, enabled = any) { Text("+1f") }
            OutlinedButton(onClick = { batch(false) { d, _ -> CaptionBatch.shift(d, sel, half) } }, enabled = any) { Text("+0.5s") }
            OutlinedButton(onClick = { assigning = true }, enabled = any) { Text("Speaker…") }
            DeleteButton(enabled = any) { batch(true) { d, _ -> CaptionBatch.delete(d, sel) } }
        }
        if (cues.isEmpty()) {
            Text(
                "No captions yet. Tap ＋ Add, or import an .srt/.vtt from the Captions menu.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(cues, key = { it.id }) { clip ->
                val checked = clip.id in sel
                val active = playheadUs in clip
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable {
                            // Tap a caption to retype it right here; the list stays; Advanced opens the full editor.
                            vm.preview.pause(); vm.select(clip.id); vm.seekTo(clip.startUs)
                            inlineText = Captions.text(doc, clip); inlineAll = false; inlineId = clip.id
                        }
                        .padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { panel.selected = if (it) sel + clip.id else sel - clip.id },
                    )
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        val who = Captions.speaker(doc, clip)?.let { " · $it" }.orEmpty()
                        Text("${formatTime(clip.startUs)} → ${formatTime(clip.endUs)}$who", style = MaterialTheme.typography.labelSmall)
                        if (inlineId == clip.id) {
                            OutlinedTextField(inlineText, { inlineText = it }, Modifier.fillMaxWidth(), minLines = 2, readOnly = Captions.isQuran(doc, clip))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(inlineAll, { inlineAll = it })
                                Text("Apply to all with the same text", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { inlineId = null }) { Text("Cancel") }
                                TextButton(onClick = { inlineId = null; panel.edit(vm, clip.id) }) { Text("Advanced") }
                                TextButton(onClick = {
                                    val text = inlineText
                                    val all = inlineAll
                                    inlineId = null
                                    if (text != Captions.text(doc, clip)) vm.editCaptions { d, newId -> CaptionBatch.setText(d, clip.id, text, all, newId) }
                                }) { Text("Save") }
                            }
                        } else {
                            Text(
                                Captions.text(doc, clip).ifBlank { "(empty)" },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    if (inlineId != clip.id) {
                        TextButton(onClick = { panel.edit(vm, clip.id) }) { Text("Advanced") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CaptionEdit(
    vm: EditorViewModel,
    doc: ProjectDocument,
    clip: Clip,
    playheadUs: Long,
    panel: CaptionPanelState,
    onPickFont: () -> Unit,
) {
    val track = trackOf(doc, clip.id)
    val cues = captionsOf(doc, track?.id)
    val index = cues.indexOfFirst { it.id == clip.id }
    val style = Captions.primaryTrack(doc)?.let { Captions.style(doc, it.id) } ?: SubtitleStyle()
    val latestStyle by androidx.compose.runtime.rememberUpdatedState(style)
    val frameUs = doc.timeline.frameRate.timeOfFrame(1)
    fun retime(startUs: Long, endUs: Long) {
        vm.setCaptionSpan(clip.id, startUs, endUs)
        vm.seekTo(startUs)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Header and text box stay pinned; only the options below scroll, so typing never hides the box.
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { panel.showList(vm) }) { Text("‹ All captions") }
            Text("${index + 1} of ${cues.size}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { panel.edit(vm, cues[index - 1].id) }, enabled = index > 0) { Text("◀ Prev") }
            TextButton(onClick = { panel.edit(vm, cues[index + 1].id) }, enabled = index in 0 until cues.lastIndex) { Text("Next ▶") }
        }
        OutlinedTextField(
            value = panel.draft,
            onValueChange = { panel.draft = it },
            label = { Text(if (cues.getOrNull(index)?.let { Captions.isQuran(doc, it) } == true) "Quran verse (locked)" else "Caption") },
            readOnly = cues.getOrNull(index)?.let { Captions.isQuran(doc, it) } == true,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 3,
        )
        val tabs = CaptionTab.entries
        var chosen by rememberSaveable { mutableStateOf(CaptionTab.STYLES) }
        // Same tab row as the text editor (Styles, Font, Size, Color, Format, Animation); Edit holds this caption's own tools.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (t in tabs) {
                val on = chosen == t
                val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.width(58.dp).clip(RoundedCornerShape(8.dp)).clickable { chosen = t }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (t == CaptionTab.COLOR) ColorWheel(Modifier.size(20.dp)) else Text(t.glyph, color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(t.label, color = tint, style = MaterialTheme.typography.labelSmall)
                    Box(Modifier.padding(top = 2.dp).size(16.dp, 2.dp).background(if (on) tint else Color.Transparent))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val set = { s: SubtitleStyle -> vm.setSubtitleStyle(s) }
        when (chosen) {
            CaptionTab.EDIT -> {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(panel.applyToAll, { panel.applyToAll = it })
            Text("Apply to all captions with the same text", style = MaterialTheme.typography.bodySmall)
        }
        SpeakerRow(vm, doc, clip, panel)
        TimeRow("Start", clip.startUs, frameUs) { retime(it, clip.endUs) }
        TimeRow("End", clip.endUs, frameUs) { retime(clip.startUs, it) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = {
                // Time: the playhead if it is inside the caption, else the middle. Text: the cursor if it is
                // inside the text, else the word break nearest the same point.
                val at = if (playheadUs > clip.startUs && playheadUs < clip.endUs) playheadUs else clip.startUs + clip.durationUs / 2
                val cursor = panel.draft.selection.start.takeIf { it > 0 && it < panel.draft.text.length }
                panel.restructure(vm, clip) { d, id -> CaptionBatch.split(d, clip.id, at, id, cursor).first }
            }) { Text("Split here") }
            OutlinedButton(onClick = { panel.restructure(vm, clip) { d, _ -> CaptionBatch.mergeUp(d, listOf(clip.id)) } }, enabled = index > 0) {
                Text("Merge ↑")
            }
            OutlinedButton(
                onClick = { panel.restructure(vm, clip) { d, _ -> CaptionBatch.mergeDown(d, listOf(clip.id)) } },
                enabled = index in 0 until cues.lastIndex,
            ) { Text("Merge ↓") }
            DeleteButton { panel.deleteEditing(vm, clip) }
        }

            }
            CaptionTab.STYLES -> CaptionStyleLibrary(style, panel.draft.text, rememberTypeface(vm.fonts, style.fontKey), showEffects = false, showTuning = true, trendSettings = vm.captionAi.settings, onChange = set)
            CaptionTab.FONT -> CaptionFontTab(vm, style, panel.draft.text, onPickFont, set)
            CaptionTab.SIZE -> {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubtitleStyle.SIZES.forEachIndexed { i, size ->
                        FilterChip(selected = style.sizeFraction == size, onClick = { set(style.copy(sizeFraction = size)) }, label = { Text(listOf("S", "M", "L", "XL")[i]) })
                    }
                }
                // Exact size for every caption (P2-20): text height in pixels on a 1080p frame.
                var sizeDrag by remember(style.sizeFraction) { mutableFloatStateOf(style.sizeFraction) }
                ValueSlider("Size", sizeDrag, 0.02f..0.15f, { "${(it * 1080).roundToInt()}" }, { sizeDrag = (it * 1080).roundToInt() / 1080f }, { set(style.copy(sizeFraction = sizeDrag)) }, scale = 1080f)
            }
            CaptionTab.COLOR -> CaptionColorTab(style, set)
            CaptionTab.FORMAT -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = style.uppercase, onClick = { set(style.copy(uppercase = !style.uppercase)) }, label = { Text("AA  Caps") })
                    FilterChip(selected = style.showSpeakers, onClick = { set(style.copy(showSpeakers = !style.showSpeakers)) }, label = { Text("Speaker names") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = style.bold, onClick = { set(style.copy(bold = !style.bold, presetId = null)) }, label = { Text("B", fontWeight = FontWeight.Black) })
                    FilterChip(selected = style.italic, onClick = { set(style.copy(italic = !style.italic, presetId = null)) }, label = { Text("I  Italic") })
                    FilterChip(selected = style.underline, onClick = { set(style.copy(underline = !style.underline, presetId = null)) }, label = { Text("U  Underline") })
                }
                var spacing by remember(style.letterSpacing) { mutableFloatStateOf(style.letterSpacing) }
                var lines by remember(style.lineSpacing) { mutableFloatStateOf(style.lineSpacing) }
                if (ArabicText.hasArabic(panel.draft.text)) {
                    Text("Letter spacing is off for Arabic so the letters stay joined.", style = MaterialTheme.typography.bodySmall)
                } else {
                    ValueSlider("Letter spacing", spacing, -0.1f..0.6f, { "${(it * 100).roundToInt()}" }, { spacing = it }, { set(style.copy(letterSpacing = spacing, presetId = null)) })
                }
                ValueSlider("Line spacing", lines, 0.6f..2.5f, { "%.1f".format(it) }, { lines = it }, { set(style.copy(lineSpacing = lines, presetId = null)) })
                Text("Position", style = MaterialTheme.typography.labelLarge)
                // The preview follows the drag live; the style is saved on release, so one drag is one undo step.
                Slider(
                    value = panel.dragPositionY ?: style.positionY,
                    onValueChange = { panel.dragPositionY = it },
                    onValueChangeFinished = {
                        panel.dragPositionY?.let { set(style.copy(positionY = it)) }
                        panel.dragPositionY = null
                    },
                    valueRange = 0.08f..0.95f,
                )
            }
            CaptionTab.BEHIND -> BehindTab(vm, style.behind) { vm.setSubtitleStyle(latestStyle.copy(behind = it)) }
            CaptionTab.LAYERS -> CaptionLayersTab(vm, panel)
            CaptionTab.SAVED -> CaptionSavedTab(vm, style, set)
            CaptionTab.ANIMATION -> {
                CaptionStyleLibrary(style, panel.draft.text, rememberTypeface(vm.fonts, style.fontKey), showStyles = false, onChange = set)
                Text("Text effects", style = MaterialTheme.typography.titleSmall)
                if (style.fx != null || style.wordFx != WordFx.NONE) {
                    // One tap clears word effects, special effects, kinetic and 3D; style, position and wording stay.
                    FilterChip(selected = false, onClick = { set(style.copy(fx = null, wordFx = WordFx.NONE, presetId = null)) }, label = { Text("↺ Reset all effects") })
                }
                CaptionFxControls(style, ArabicText.hasArabic(panel.draft.text), set)
            }
        }
        Button(onClick = { panel.close(vm) }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}

/** Extra text, emoji and shapes over the video: added as title layers at the playhead, then edited in the text editor. */
@Composable
private fun CaptionLayersTab(vm: EditorViewModel, panel: CaptionPanelState) {
    fun add(style: TitleStyle) { panel.close(vm); vm.addTitle(style) }
    Text("Layers", style = MaterialTheme.typography.titleSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = false, onClick = { add(TitleStyle(text = "Text")) }, label = { Text("+ Text") })
        FilterChip(selected = false, onClick = { add(TitleStyle(text = "★")) }, label = { Text("+ Emoji/icon") })
    }
    Text("A new layer opens in the text editor; captions stay as they are.", style = MaterialTheme.typography.bodySmall)
}

/** Save the caption look and reuse it later (all captions on the track). */
@Composable
private fun CaptionSavedTab(vm: EditorViewModel, style: SubtitleStyle, set: (SubtitleStyle) -> Unit) {
    LaunchedEffect(Unit) { vm.loadPresets() }
    val presets by vm.presets.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    Text("My caption styles", style = MaterialTheme.typography.titleSmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Style name") }, singleLine = true, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.saveCaptionPreset(style, name); name = "" }) { Text("Save") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in presets.filter { it.subtitle != null }) {
            FilterChip(selected = false, onClick = { p.subtitle?.let(set) }, label = { Text(p.name) })
        }
    }
}

private enum class CaptionTab(val glyph: String, val label: String) {
    STYLES("T", "Styles"), FONT("Ff", "Font"), SIZE("AA", "Size"), COLOR("", "Color"), FORMAT("≡", "Format"),
    ANIMATION("✦", "Animation"), BEHIND("◐", "Behind"), LAYERS("⧉", "Layers"), SAVED("☆", "Saved"), EDIT("✎", "Edit"),
}

@Composable
private fun CaptionFontTab(vm: EditorViewModel, style: SubtitleStyle, sample: String, onMore: () -> Unit, set: (SubtitleStyle) -> Unit) {
    val fonts by vm.fonts.fonts.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Font", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TextButton(onClick = onMore) { Text("+ More fonts") }
    }
    FontRow("Default", null, style.fontKey == null, sample, vm) { set(style.copy(fontKey = null, presetId = null)) }
    for (f in fonts) FontRow(f.family, f.key, style.fontKey == f.key, sample, vm) { set(style.copy(fontKey = f.key, presetId = null)) }
}

private enum class CaptionColorTarget(val label: String) { TEXT("Text"), STROKE("Stroke"), SHADOW("Shadow"), BACKGROUND("Background"), GLOW("Glow"), GRADIENT("Gradient") }

/** Swatches, custom color picker and opacity for text, stroke, shadow, background, glow and gradient (as in the text editor). */
/** A percent slider that saves when the finger lifts. */
@Composable
internal fun StyleSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: (Float) -> String = ::percent, scale: Float = 100f, onDone: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    ValueSlider(label, v, range, show, { v = it }, { onDone(v) }, scale)
}

@Composable
private fun CaptionColorTab(style: SubtitleStyle, set: (SubtitleStyle) -> Unit) {
    var target by rememberSaveable { mutableStateOf(CaptionColorTarget.TEXT) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for (t in CaptionColorTarget.entries) {
            Text(
                t.label,
                color = if (t == target) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { target = t }.padding(vertical = 4.dp),
            )
        }
    }
    val current: Int? = when (target) {
        CaptionColorTarget.TEXT -> style.color
        CaptionColorTarget.STROKE -> style.outlineColor.takeIf { style.outlineFraction > 0f }
        CaptionColorTarget.SHADOW -> style.shadowColor.takeIf { style.shadow }
        CaptionColorTarget.BACKGROUND -> style.boxColor
        CaptionColorTarget.GLOW -> style.glowColor
        CaptionColorTarget.GRADIENT -> style.gradientColor
    }
    fun withColor(s: SubtitleStyle, c: Int?): SubtitleStyle = when (target) {
        CaptionColorTarget.TEXT -> s.copy(color = c ?: s.color)
        CaptionColorTarget.STROKE -> if (c == null) s.copy(outlineFraction = 0f) else s.copy(outlineColor = c, outlineFraction = s.outlineFraction.takeIf { it > 0f } ?: SubtitleStyle().outlineFraction)
        CaptionColorTarget.SHADOW -> if (c == null) s.copy(shadow = false) else s.copy(shadowColor = c, shadow = true)
        CaptionColorTarget.BACKGROUND -> s.copy(boxColor = c)
        CaptionColorTarget.GLOW -> s.copy(glowColor = c)
        CaptionColorTarget.GRADIENT -> s.copy(gradientColor = c)
    }
    val keepOpacity = current?.let(TitleStyle::opacity) ?: if (target == CaptionColorTarget.BACKGROUND) 0.8f else 1f
    Swatches(SubtitleStyle.COLORS + TitleStyle.PALETTE, current, allowNone = target != CaptionColorTarget.TEXT) { c ->
        set(withColor(style, c?.let { TitleStyle.withOpacity(it, keepOpacity) }).copy(presetId = null))
    }
    if (current != null && (target == CaptionColorTarget.BACKGROUND || target == CaptionColorTarget.SHADOW)) {
        var o by remember(current) { mutableFloatStateOf(TitleStyle.opacity(current)) }
        ValueSlider("Opacity", o, 0f..1f, ::percent, { o = it }, { set(withColor(style, TitleStyle.withOpacity(current, o)).copy(presetId = null)) })
    }
    if (target == CaptionColorTarget.SHADOW && style.shadow) {
        StyleSlider("Blur", style.shadowBlur, 0f..0.3f) { set(style.copy(shadowBlur = it, presetId = null)) }
        StyleSlider("X offset", style.shadowDx, -0.2f..0.2f) { set(style.copy(shadowDx = it, presetId = null)) }
        StyleSlider("Y offset", style.shadowDy, -0.2f..0.2f) { set(style.copy(shadowDy = it, presetId = null)) }
    }
    if (target == CaptionColorTarget.BACKGROUND && style.boxColor != null) {
        StyleSlider("Radius", style.boxRadius, 0f..1f) { set(style.copy(boxRadius = it, presetId = null)) }
        StyleSlider("X padding", style.boxPadX, 0f..1.2f) { set(style.copy(boxPadX = it, presetId = null)) }
        StyleSlider("Y padding", style.boxPadY, 0f..1f) { set(style.copy(boxPadY = it, presetId = null)) }
    }
    if (target == CaptionColorTarget.STROKE && style.outlineFraction > 0f) {
        var w by remember(style.outlineFraction) { mutableFloatStateOf(style.outlineFraction) }
        ValueSlider("Width", w, 0.001f..0.02f, { "${(it * 1000).roundToInt()}" }, { w = it }, { set(style.copy(outlineFraction = w, presetId = null)) }, scale = 1000f)
    }
}

/** Who says this caption: the speakers in use, None, or a new name. */
@Composable
private fun SpeakerRow(vm: EditorViewModel, doc: ProjectDocument, clip: Clip, panel: CaptionPanelState) {
    val current = Captions.speaker(doc, clip)
    var adding by rememberSaveable { mutableStateOf(false) }
    fun set(who: String?) {
        panel.commit(vm)
        vm.editCaptions { d, id -> Captions.setSpeaker(d, listOf(clip.id), who, id) }
    }
    if (adding) AssignSpeakerDialog(emptyList(), onDismiss = { adding = false }) { adding = false; set(it) }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Speaker", style = MaterialTheme.typography.labelLarge)
        FilterChip(selected = current == null, onClick = { set(null) }, label = { Text("None") })
        Captions.speakers(doc).forEach { who -> FilterChip(selected = current == who, onClick = { set(who) }, label = { Text(who) }) }
        TextButton(onClick = { adding = true }) { Text("＋ New") }
    }
}

/** Pick a speaker for captions: one in use, None, or a new name. */
@Composable
private fun AssignSpeakerDialog(speakers: List<String>, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speaker") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                speakers.forEach { who -> OutlinedButton(onClick = { onPick(who) }, modifier = Modifier.fillMaxWidth()) { Text(who) } }
                if (speakers.isNotEmpty()) OutlinedButton(onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth()) { Text("None") }
                OutlinedTextField(name, { name = it }, label = { Text("New name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onPick(name) }, enabled = name.isNotBlank()) { Text("Use name") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Rename speakers everywhere (e.g. "Speaker 1" to "Ali") and choose whether names show on the video. */
@Composable
private fun SpeakersDialog(vm: EditorViewModel, doc: ProjectDocument, onDismiss: () -> Unit) {
    val speakers = Captions.speakers(doc)
    val names = remember(speakers) { speakers.map { mutableStateOf(it) } }
    val style = Captions.primaryTrack(doc)?.let { Captions.style(doc, it.id) } ?: SubtitleStyle()
    var show by rememberSaveable { mutableStateOf(style.showSpeakers) }
    val fonts by vm.fonts.fonts.collectAsState()
    val looks = remember(speakers) { speakers.map { mutableStateOf(doc.speakerLooks[it] ?: SpeakerLook()) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speakers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                speakers.forEachIndexed { i, who ->
                    OutlinedTextField(names[i].value, { names[i].value = it }, label = { Text(who) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val look = looks[i].value
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(selected = look.color == null, onClick = { looks[i].value = look.copy(color = null) }, label = { Text("Track colour") })
                        SubtitleStyle.COLORS.forEach { c ->
                            Box(
                                Modifier.size(28.dp).background(Color(c), CircleShape)
                                    .border(if (look.color == c) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    .clickable { looks[i].value = look.copy(color = c) },
                            )
                        }
                        PickerSwatch(look.color, 28) { looks[i].value = look.copy(color = it) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("S" to 0.8f, "M" to 1f, "L" to 1.25f).forEach { (n, k) ->
                            FilterChip(selected = look.sizeScale == k, onClick = { looks[i].value = look.copy(sizeScale = k) }, label = { Text(n) })
                        }
                        FilterChip(selected = look.uppercase == true, onClick = { looks[i].value = look.copy(uppercase = if (look.uppercase == true) null else true) }, label = { Text("AA") })
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = look.fontKey == null, onClick = { looks[i].value = look.copy(fontKey = null) }, label = { Text("Track font") })
                        fonts.forEach { f ->
                            FilterChip(selected = look.fontKey == f.key, onClick = { looks[i].value = look.copy(fontKey = f.key) }, label = { Text(f.family) })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show names on the video and in files", Modifier.weight(1f))
                    Switch(checked = show, onCheckedChange = { show = it })
                }
                Text("Clear a name to remove that speaker's tag.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val renames = speakers.indices.filter { names[it].value.trim() != speakers[it] }
                val looksChanged = speakers.indices.any { looks[it].value != (doc.speakerLooks[speakers[it]] ?: SpeakerLook()) }
                if (renames.isNotEmpty() || looksChanged) {
                    // Two steps through placeholders, so swapping two names works.
                    vm.editCaptions { d, _ ->
                        val parked = renames.fold(d) { acc, i -> Captions.renameSpeaker(acc, speakers[i], "\u0000$i") }
                        val renamed = renames.fold(parked) { acc, i -> Captions.renameSpeaker(acc, "\u0000$i", names[i].value) }
                        speakers.indices.fold(renamed) { acc, i ->
                            val who = names[i].value.trim()
                            if (who.isEmpty()) acc else Captions.setSpeakerLook(acc, who, looks[i].value)
                        }
                    }
                }
                if (show != style.showSpeakers) vm.setSubtitleStyle(style.copy(showSpeakers = show))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun TimeRow(label: String, timeUs: Long, frameUs: Long, onChange: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton(onClick = { onChange(timeUs - frameUs) }) { Text("◀ 1f") }
        Text(formatTime(timeUs), style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = { onChange(timeUs + frameUs) }) { Text("1f ▶") }
    }
}

private const val SHIFT_SECONDS = 0.5
