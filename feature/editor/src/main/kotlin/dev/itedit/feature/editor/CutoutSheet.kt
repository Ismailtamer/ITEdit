package dev.itedit.feature.editor

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.CutoutMattes
import dev.itedit.core.media.CutoutPreview
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Cutout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI background removal (N-09): finds the subject on the device, then lets the edge be reshaped live. The preview
 * shows what stays over a checkerboard; the player and export use the same matte.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CutoutSheet(vm: EditorViewModel, clip: Clip, media: MediaRef, sourceUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val busy by vm.cutoutBusy.collectAsState()
    val cutout = clip.cutout
    var softness by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.softness ?: 0.2f) }
    var grow by remember(cutout?.matteId) { mutableFloatStateOf(cutout?.grow ?: 0f) }
    var invert by remember(cutout?.matteId) { mutableStateOf(cutout?.invert ?: false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cutout", style = MaterialTheme.typography.titleLarge)
            if (cutout == null) {
                Text(
                    "Removes the background on your phone, free and offline. Works best on people. On the main track the removed part " +
                        "turns black; put the clip on an overlay lane to see what is underneath.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val progress = busy
                if (progress != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.padding(4.dp))
                        Text("Finding the subject… $progress%", Modifier.padding(top = 12.dp))
                    }
                } else {
                    Button(onClick = { vm.buildCutout(clip, media) }) { Text("Remove background") }
                }
            } else {
                val live = Cutout(cutout.matteId, softness, grow, invert)
                val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, live, sourceUs) {
                    value = withContext(Dispatchers.Default) {
                        val matte = CutoutMattes.load(context, live.matteId) ?: return@withContext null
                        val still = FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 480)
                            ?: return@withContext null
                        CutoutPreview.render(still, matte, sourceUs, live).asImageBitmap()
                    }
                }
                preview?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height), contentScale = ContentScale.Fit) }
                    ?: Text("Matte not found on this device. Tap Redo.", style = MaterialTheme.typography.bodySmall)
                val commit = { vm.setCutout(clip.id, live) }
                Text("Edge softness", style = MaterialTheme.typography.labelMedium)
                Slider(softness, { softness = it }, onValueChangeFinished = { commit() }, valueRange = 0f..1f)
                Text("Shrink  ◂  ▸  Grow", style = MaterialTheme.typography.labelMedium)
                Slider(grow, { grow = it }, onValueChangeFinished = { commit() }, valueRange = -1f..1f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(invert, { invert = !invert; vm.setCutout(clip.id, Cutout(cutout.matteId, softness, grow, invert)) }, label = { Text("Keep background instead") })
                }
                val progress = busy
                if (progress != null) Text("Finding the subject… $progress%")
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.buildCutout(clip, media) }) { Text("Redo") }
                    TextButton(onClick = { vm.setCutout(clip.id, null); onDismiss() }) { Text("Remove cutout") }
                }
            }
        }
    }
}
