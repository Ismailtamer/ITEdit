package dev.itedit.feature.editor

import dev.itedit.core.subtitle.SubtitleFormats
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.remember
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.Typeface
import dev.itedit.core.media.CaptionRenderer
import dev.itedit.core.project.CaptionWords
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.storage.FontLibrary

/** Draws visible caption layer(s) under the playhead over the preview with the export's renderer, word animations included. */
@Composable
internal fun CaptionOverlay(
    doc: ProjectDocument,
    playheadUs: Long,
    fonts: FontLibrary,
    modifier: Modifier = Modifier,
    override: CaptionOverride? = null,
    drag: CaptionDrag? = null,
    precomputedLayers: List<dev.itedit.core.media.CaptionRenderLayer>? = null,
) {
    val layers = precomputedLayers ?: rememberVisibleCaptionLayers(doc, playheadUs, fonts, override, drag)
    if (layers.none { it.cue != null }) return
    val renderer = remember { CaptionRenderer() }
    Canvas(modifier) {
        renderer.drawLayers(drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), layers, doc.bilingualMode, playheadUs)
    }
}

@Composable
internal fun rememberTypeface(fonts: FontLibrary, key: String?): Typeface? {
    val face by produceState<Typeface?>(null, key) { value = key?.let { fonts.typeface(it) } }
    return face
}

/** Captions menu: caption list, import, add a caption at the playhead, export standalone files. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitlesMenu(
    hasCaptions: Boolean,
    onEditAll: () -> Unit,
    onAuto: () -> Unit,
    onTranslate: () -> Unit,
    onImport: () -> Unit,
    onAdd: () -> Unit,
    onExportSrt: () -> Unit,
    onExportVtt: () -> Unit,
    onTools: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Captions", style = MaterialTheme.typography.titleLarge)
            Button(onClick = onAuto, modifier = Modifier.fillMaxWidth()) { Text("Auto captions (offline)") }
            OutlinedButton(onClick = onTranslate, enabled = hasCaptions, modifier = Modifier.fillMaxWidth()) { Text("Translate captions") }
            OutlinedButton(onClick = onEditAll, modifier = Modifier.fillMaxWidth()) { Text("Edit captions (list, merge, split)") }
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add caption at playhead") }
            OutlinedButton(onClick = onTools, enabled = hasCaptions, modifier = Modifier.fillMaxWidth()) { Text("Tools: timing, find & replace, line wrap, QA check") }
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import .srt or .vtt") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportSrt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .srt") }
                OutlinedButton(onClick = onExportVtt, enabled = hasCaptions, modifier = Modifier.weight(1f)) { Text("Export .vtt") }
            }
        }
    }
}

/** Returns a function that asks where to save the captions in one of [SubtitleFormats.EXPORTS] and writes them there. */
@Composable
internal fun rememberCaptionSaver(vm: EditorViewModel): (extension: String, name: String) -> Unit {
    val formats = SubtitleFormats.EXPORTS + listOf(
        "bilingual-srt" to "application/x-subrip",
        "bilingual-ass" to "text/plain",
    )
    val launchers = formats.associate { (ext, mime) ->
        ext to androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument(mime)) { uri ->
            if (uri != null) vm.exportSubtitles(uri, ext)
        }
    }
    return { ext, name ->
        val fileSuffix = when (ext) {
            "bilingual-srt" -> "bilingual.srt"
            "bilingual-ass" -> "bilingual.ass"
            else -> ext
        }
        launchers[ext]?.launch("$name.$fileSuffix")
    }
}
