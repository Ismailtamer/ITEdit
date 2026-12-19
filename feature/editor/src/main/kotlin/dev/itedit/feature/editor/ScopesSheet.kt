package dev.itedit.feature.editor

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.project.ColorGrade
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.Scopes
import dev.itedit.core.timeline.TrackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ln
import kotlin.math.max

private enum class Scope(val label: String) { WAVEFORM("Waveform"), VECTOR("Vectorscope"), HISTOGRAM("Histogram") }

/**
 * Color scopes (P2-21) for the main-track frame at the playhead, with the clip's color grade applied (LUTs and
 * effects are not included). Recomputed when the playhead or grade changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScopesSheet(doc: ProjectDocument, playable: ProjectDocument, playheadUs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Same main track as RenderPlan: muted tracks are hidden, not just silent.
    val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO && !it.muted }
    val clip = main?.clips?.firstOrNull { playheadUs in it }
    val media = clip?.let { playable.mediaById(it.mediaId) }
    val sourceUs = clip?.sourceAt(playheadUs) ?: 0L
    val color = clip?.props?.colorAt(clip.color, sourceUs)
    val result by produceState<Scopes.Result?>(null, media?.id, sourceUs, color) {
        value = null
        if (media == null) return@produceState
        kotlinx.coroutines.delay(120)
        value = withContext(Dispatchers.Default) {
            val bmp = withContext(Dispatchers.IO) {
                FrameGrabber.still(context, media, Uri.parse(media.bundledPath ?: media.originalUri), sourceUs, 256)
            } ?: return@withContext null
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            try {
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            } finally {
                bmp.recycle()
            }
            Scopes.analyze(pixels, w, h, color?.let { ColorGrade.matrix(it) })
        }
    }
    var scope by remember { mutableStateOf(Scope.WAVEFORM) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Scopes", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Scope.entries.forEach { s -> FilterChip(selected = scope == s, onClick = { scope = s }, label = { Text(s.label) }) }
            }
            val r = result
            val box = Modifier.fillMaxWidth().height(220.dp).background(Color(0xFF101010))
            when {
                media == null -> Text("Move the playhead over a clip on the main track.")
                r == null -> Box(box, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                scope == Scope.WAVEFORM -> Canvas(box) { drawWaveform(r) }
                scope == Scope.VECTOR -> Box(box, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp)) { drawVectorscope(r) }
                }
                else -> Canvas(box) { drawHistogram(r) }
            }
            Text(
                "Shows the main-track frame with its color grade. LUTs and effects are not included.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Brightness for a count: log scale so sparse values still show. */
private fun glow(count: Int, max: Int): Float = if (count == 0) 0f else (ln(1f + count) / ln(1f + max)).coerceIn(0.15f, 1f)

private fun DrawScope.drawWaveform(r: Scopes.Result) {
    val peak = r.waveform.maxOrNull() ?: 0
    val cw = size.width / r.columns
    val lh = size.height / r.levels
    for (c in 0 until r.columns) for (l in 0 until r.levels) {
        val n = r.waveform[c * r.levels + l]
        if (n > 0) drawRect(Color(0xFF7CFC00).copy(alpha = glow(n, peak)), Offset(c * cw, size.height - (l + 1) * lh), Size(cw, lh))
    }
    // 0, 50 and 100 % guides.
    for (f in listOf(0f, 0.5f, 1f)) drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, size.height * (1 - f)), Offset(size.width, size.height * (1 - f)))
}

private fun DrawScope.drawVectorscope(r: Scopes.Result) {
    val n = r.vectorSize
    val peak = r.vectorscope.maxOrNull() ?: 0
    val cell = size.width / n
    for (y in 0 until n) for (x in 0 until n) {
        val c = r.vectorscope[y * n + x]
        if (c > 0) drawRect(Color.White.copy(alpha = glow(c, peak)), Offset(x * cell, y * cell), Size(cell, cell))
    }
    val centre = Offset(size.width / 2, size.height / 2)
    drawCircle(Color.White.copy(alpha = 0.3f), size.width / 2, centre, style = Stroke(1.dp.toPx()))
    drawCircle(Color.White.copy(alpha = 0.3f), size.width / 4, centre, style = Stroke(1.dp.toPx()))
    drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, centre.y), Offset(size.width, centre.y))
    drawLine(Color.White.copy(alpha = 0.2f), Offset(centre.x, 0f), Offset(centre.x, size.height))
}

private fun DrawScope.drawHistogram(r: Scopes.Result) {
    val colors = listOf(Color(0xFFFF5252), Color(0xFF69F0AE), Color(0xFF448AFF), Color.White)
    // Ignore the extreme bins for scaling so clipped blacks/whites don't flatten everything else.
    val peak = max(1, r.histogram.maxOf { h -> (1..254).maxOf { h[it] } })
    val bw = size.width / 256
    r.histogram.forEachIndexed { i, h ->
        val c = colors[i].copy(alpha = if (i == 3) 0.35f else 0.5f)
        for (b in 0 until 256) {
            val v = (h[b].toFloat() / peak).coerceAtMost(1f) * size.height
            if (v > 0f) drawRect(c, Offset(b * bw, size.height - v), Size(bw, v))
        }
    }
}
