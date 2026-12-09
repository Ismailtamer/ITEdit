package dev.itedit.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.SubtitleStyle
import dev.itedit.core.storage.FontLibrary
import dev.itedit.core.timeline.Clip

/** Draws the caption under the playhead over the preview, styled like the export will be (P1-08b). */
@Composable
internal fun CaptionOverlay(doc: ProjectDocument, playheadUs: Long, fonts: FontLibrary, modifier: Modifier = Modifier) {
    val track = Captions.primaryTrack(doc) ?: return
    val clip = track.clips.firstOrNull { Captions.isCaption(it) && playheadUs in it } ?: return
    val text = Captions.text(doc, clip).ifBlank { return }
    val style = Captions.style(doc, track.id)
    val family = rememberFontFamily(fonts, style.fontKey)
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val h = constraints.maxHeight.toFloat()
        val fontSize = with(density) { (style.sizeFraction * h).toSp() }
        val base = TextStyle(fontSize = fontSize, fontFamily = family, textAlign = TextAlign.Center)
        val centerY = with(density) { (style.positionY * h).toDp() }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).offset(y = centerY - with(density) { fontSize.toDp() }),
            contentAlignment = Alignment.Center,
        ) {
            if (style.outlineFraction > 0f) {
                Text(
                    text,
                    style = base.copy(
                        color = Color(style.outlineColor),
                        drawStyle = Stroke(width = style.outlineFraction * h * 2),
                    ),
                )
            }
            Text(text, style = base.copy(color = Color(style.color)))
        }
    }
}

@Composable
private fun rememberFontFamily(fonts: FontLibrary, key: String?): FontFamily? {
    val family by produceState<FontFamily?>(null, key) {
        value = key?.let { fonts.typeface(it) }?.let { FontFamily(it) }
    }
    return family
}

/** Subtitles menu: import, add a caption at the playhead, export standalone files. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitlesMenu(
    hasCaptions: Boolean,
    onImport: () -> Unit,
    onAdd: () -> Unit,
    onExportSrt: () -> Unit,
    onExportVtt: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Subtitles", style = MaterialTheme.typography.titleLarge)
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add caption at playhead") }
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import .srt or .vtt") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportSrt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .srt") }
                OutlinedButton(onClick = onExportVtt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .vtt") }
            }
        }
    }
}

/** Cue editor: text, frame-accurate timing, and the track's caption style with live preview above. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CaptionEditorSheet(
    vm: EditorViewModel,
    doc: ProjectDocument,
    clip: Clip,
    onPickFont: () -> Unit,
    onDismiss: () -> Unit,
) {
    val track = Captions.primaryTrack(doc)
    val style = track?.let { Captions.style(doc, it.id) } ?: SubtitleStyle()
    var text by remember(clip.id) { mutableStateOf(Captions.text(doc, clip)) }
    val frameUs = doc.timeline.frameRate.timeOfFrame(1)
    fun saveText() {
        if (text != Captions.text(doc, clip)) vm.setCaptionText(clip.id, text)
    }

    ModalBottomSheet(onDismissRequest = { saveText(); onDismiss() }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Caption") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            TimeRow("Start", clip.startUs, frameUs) { vm.setCaptionSpan(clip.id, it, clip.endUs) }
            TimeRow("End", clip.endUs, frameUs) { vm.setCaptionSpan(clip.id, clip.startUs, it) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Style (all captions)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onPickFont) { Text("Font…") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SubtitleStyle.SIZES.forEachIndexed { i, size ->
                    FilterChip(
                        selected = style.sizeFraction == size,
                        onClick = { vm.setSubtitleStyle(style.copy(sizeFraction = size)) },
                        label = { Text(listOf("S", "M", "L", "XL")[i]) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SubtitleStyle.COLORS.forEach { c ->
                    Box(
                        Modifier.size(32.dp).background(Color(c), CircleShape)
                            .border(if (style.color == c) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            .clickable { vm.setSubtitleStyle(style.copy(color = c)) },
                    )
                }
                Text("Outline", Modifier.padding(start = 8.dp))
                Switch(
                    checked = style.outlineFraction > 0f,
                    onCheckedChange = { on ->
                        vm.setSubtitleStyle(style.copy(outlineFraction = if (on) SubtitleStyle().outlineFraction else 0f))
                    },
                )
            }
            Text("Position", style = MaterialTheme.typography.labelLarge)
            // Commit on release only, so one drag is one undo step.
            var position by remember(style.positionY) { mutableFloatStateOf(style.positionY) }
            Slider(
                value = position,
                onValueChange = { position = it },
                onValueChangeFinished = { vm.setSubtitleStyle(style.copy(positionY = position)) },
                valueRange = 0.08f..0.95f,
            )
            Button(onClick = { saveText(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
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
