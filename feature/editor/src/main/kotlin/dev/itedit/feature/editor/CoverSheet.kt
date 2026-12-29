package dev.itedit.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.itedit.core.project.CoverTextPosition
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.VideoCover
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * VN-style cover: any moment of the video or a photo, with optional text. The preview shows the source frame in
 * the export shape; the exported cover art is the finished frame (effects, titles) with the same text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoverSheet(vm: EditorViewModel, doc: ProjectDocument, playheadUs: Long, onDismiss: () -> Unit) {
    val duration = doc.timeline.durationUs
    var draft by remember { mutableStateOf(doc.cover ?: VideoCover(atUs = VideoCover.frameUs(playheadUs, duration))) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            loading = true
            if (vm.importCoverImage(uri)) draft = draft.copy(fromImage = true) else loading = false
        }
    }
    // Debounced: the slider moves faster than frames can be decoded.
    LaunchedEffect(draft) {
        loading = true
        delay(PREVIEW_DEBOUNCE_MS)
        preview = vm.coverPreview(draft)?.asImageBitmap()
        loading = false
    }
    val (w, h) = vm.state.value.exportSettings.size
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Save stays pinned below the scrolling options so it is always visible.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Cover", style = MaterialTheme.typography.titleLarge)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.heightIn(max = 260.dp).aspectRatio(w.toFloat() / h, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    preview?.let { Image(it, "Cover preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    if (loading) CircularProgressIndicator(Modifier.size(28.dp))
                    else if (preview == null) Text("Nothing visible here", color = Color.White)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !draft.fromImage, onClick = { draft = draft.copy(fromImage = false) }, label = { Text("Video frame") })
                FilterChip(
                    selected = draft.fromImage,
                    onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    label = { Text(if (draft.fromImage) "Photo · change" else "Import photo") },
                )
            }
            if (!draft.fromImage && duration > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(draft.atUs), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { draft = draft.copy(atUs = VideoCover.frameUs(playheadUs, duration)) }) { Text("Use playhead") }
                }
                Slider(
                    value = draft.atUs.toFloat(),
                    onValueChange = { draft = draft.copy(atUs = VideoCover.frameUs(it.toLong(), duration)) },
                    valueRange = 0f..duration.toFloat(),
                )
            }
            OutlinedTextField(
                value = draft.text,
                onValueChange = { draft = draft.copy(text = it.take(MAX_TEXT)) },
                label = { Text("Cover text (optional)") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
            if (draft.hasText) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (p in CoverTextPosition.entries) {
                        FilterChip(selected = draft.textPosition == p, onClick = { draft = draft.copy(textPosition = p) }, label = { Text(p.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in VideoCover.TEXT_COLORS) {
                        Box(
                            Modifier.size(32.dp).background(Color(c.toInt()), CircleShape)
                                .border(if (draft.textColor == c) 3.dp else 1.dp, MaterialTheme.colorScheme.primary.takeIf { draft.textColor == c } ?: Color.Gray, CircleShape)
                                .clickable { draft = draft.copy(textColor = c) },
                        )
                    }
                    PickerSwatch(draft.textColor.toInt(), 32) { draft = draft.copy(textColor = it.toLong() and 0xFFFFFFFFL) }
                }
            }
            Text(
                "Added to MP4 and M4A exports as cover art (the gallery thumbnail) and used on the home screen.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (doc.cover != null) OutlinedButton(onClick = { vm.setVideoCover(null); onDismiss() }) { Text("Automatic") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { vm.setVideoCover(draft.copy(text = draft.text.trim())); onDismiss() }, enabled = preview != null) { Text("Save cover") }
            }
        }
    }
}

private const val PREVIEW_DEBOUNCE_MS = 150L
private const val MAX_TEXT = 80
