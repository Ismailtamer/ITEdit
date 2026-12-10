package dev.itedit.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import dev.itedit.core.storage.FontLibrary

/** Draws the caption under the playhead over the preview, styled like the export will be (P1-08b). */
@Composable
internal fun CaptionOverlay(
    doc: ProjectDocument,
    playheadUs: Long,
    fonts: FontLibrary,
    modifier: Modifier = Modifier,
    override: CaptionOverride? = null,
) {
    val track = Captions.primaryTrack(doc) ?: return
    val clip = track.clips.firstOrNull { Captions.isCaption(it) && playheadUs in it } ?: return
    val edited = override?.takeIf { it.clipId == clip.id }
    val text = Captions.displayText(doc, track.id, clip, edited?.text ?: Captions.text(doc, clip)).ifBlank { return }
    val style = Captions.style(doc, track.id).let { s -> edited?.positionY?.let { s.copy(positionY = it) } ?: s }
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

/** Subtitles menu: caption list, import, add a caption at the playhead, export standalone files. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitlesMenu(
    hasCaptions: Boolean,
    onEditAll: () -> Unit,
    onAuto: () -> Unit,
    onImport: () -> Unit,
    onAdd: () -> Unit,
    onExportSrt: () -> Unit,
    onExportVtt: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Subtitles", style = MaterialTheme.typography.titleLarge)
            Button(onClick = onAuto, modifier = Modifier.fillMaxWidth()) { Text("Auto captions (offline)") }
            OutlinedButton(onClick = onEditAll, modifier = Modifier.fillMaxWidth()) { Text("Edit captions (list, merge, split)") }
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add caption at playhead") }
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import .srt or .vtt") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportSrt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .srt") }
                OutlinedButton(onClick = onExportVtt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .vtt") }
            }
        }
    }
}
