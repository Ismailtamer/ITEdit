package dev.itedit.feature.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Crop
import dev.itedit.core.timeline.CropHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Crop on the picture (P2-05c): the clip's frame at the playhead with a box to drag by its corners and edges,
 * or move from inside. Same [Crop] model as the sliders; applied as one undo step.
 */
@Composable
internal fun CropEditor(vm: EditorViewModel, clip: Clip, media: MediaRef, sourceUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val frame by produceState<Bitmap?>(null, media.id, sourceUs) {
        value = withContext(Dispatchers.IO) {
            FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 1280)
        }
    }
    var crop by remember(clip.id) { mutableStateOf(clip.props.crop) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bmp = frame
                if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    Box(Modifier.aspectRatio(bmp.width.toFloat() / bmp.height)) {
                        Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        CropBox(crop) { crop = it }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { crop = Crop() }) { Text("Reset") }
                Box(Modifier.weight(1f))
                Button(onClick = { vm.setClipCrop(clip.id, crop); onDismiss() }) { Text("Apply") }
            }
        }
    }
}

@Composable
private fun CropBox(crop: Crop, onChange: (Crop) -> Unit) {
    val current by rememberUpdatedState(crop)
    val slopPx = with(LocalDensity.current) { 28.dp.toPx() }
    var handle by remember { mutableStateOf<CropHandle?>(null) }
    Canvas(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // Accumulate here: several drag events can arrive before the next recomposition.
            var working = current
            detectDragGestures(
                onDragStart = { p ->
                    val slop = slopPx / minOf(size.width, size.height)
                    working = current
                    handle = CropHandle.at(working, p.x / size.width, p.y / size.height, slop)
                },
                onDragEnd = { handle = null },
                onDragCancel = { handle = null },
            ) { change, drag ->
                val h = handle ?: return@detectDragGestures
                change.consume()
                working = working.dragged(h, drag.x / size.width, drag.y / size.height)
                onChange(working)
            }
        },
    ) {
        val l = crop.left * size.width
        val t = crop.top * size.height
        val r = (1f - crop.right) * size.width
        val b = (1f - crop.bottom) * size.height
        val dim = Color.Black.copy(alpha = 0.55f)
        drawRect(dim, Offset.Zero, Size(size.width, t))
        drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(dim, Offset(0f, t), Size(l, b - t))
        drawRect(dim, Offset(r, t), Size(size.width - r, b - t))
        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
        // Rule of thirds.
        val thin = Color.White.copy(alpha = 0.4f)
        for (i in 1..2) {
            val x = l + (r - l) * i / 3f
            val y = t + (b - t) * i / 3f
            drawLine(thin, Offset(x, t), Offset(x, b))
            drawLine(thin, Offset(l, y), Offset(r, y))
        }
        val knob = 6.dp.toPx()
        for (p in listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b), Offset((l + r) / 2, t), Offset((l + r) / 2, b), Offset(l, (t + b) / 2), Offset(r, (t + b) / 2))) {
            drawCircle(Color.White, knob, p)
        }
    }
}
