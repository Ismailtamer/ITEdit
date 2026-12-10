package dev.itedit.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.itedit.core.media.ThumbnailCache
import dev.itedit.core.media.WaveformCache
import dev.itedit.core.project.AudioMath
import dev.itedit.core.project.Waveform
import dev.itedit.core.project.Captions
import dev.itedit.core.project.Titles
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Snapping
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Callbacks from the timeline to the view model. Drags preview against [ProjectDocument] snapshots. */
interface TimelineActions {
    fun seek(timeUs: Long)
    fun zoom(factor: Float)
    fun select(clipId: String?)
    fun snapshot(): ProjectDocument?
    fun previewEdit(edit: (Timeline) -> Timeline)
    fun commitDrag(before: ProjectDocument)
    fun toggleLock(track: Track)
    fun toggleMute(track: Track)
}

private val RULER = 20.dp
private val MAIN_ROW = 60.dp
private val LANE_ROW = 34.dp
private val GAP = 4.dp
private val HEADER = 48.dp
private val HANDLE = 14.dp
private val SNAP_DISTANCE = 10.dp

private fun rowHeight(track: Track, isMain: Boolean): Dp = if (isMain) MAIN_ROW else LANE_ROW

private enum class Phase { TAP, DRAG, ZOOM, LONG_PRESS }
private enum class Zone { START, END, BODY }
private data class Hit(val track: Track, val clip: Clip, val zone: Zone, val isMain: Boolean)

/**
 * Canvas timeline with a fixed center playhead (docs/UX.md). Drag empty space to scrub, pinch to zoom,
 * tap to select, drag a selected clip's edges to trim, drag a selected lane clip to move,
 * long-press a main-track clip to reorder. Snaps to clip edges and the playhead with a haptic tick.
 */
@Composable
fun TimelineView(
    doc: ProjectDocument,
    playheadUs: Long,
    pxPerSecond: Float,
    selectedClipId: String?,
    thumbnails: ThumbnailCache,
    waveforms: WaveformCache,
    /** Bumped when thumbnails or waveforms finish loading, so the canvas redraws. */
    thumbnailVersion: Int,
    actions: TimelineActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val mainTrackId = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id

    val currentDoc by rememberUpdatedState(doc)
    val currentPlayhead by rememberUpdatedState(playheadUs)
    val currentPps by rememberUpdatedState(pxPerSecond)
    val currentSelected by rememberUpdatedState(selectedClipId)

    val rulerPx = with(density) { RULER.toPx() }
    val gapPx = with(density) { GAP.toPx() }
    val handlePx = with(density) { HANDLE.toPx() }
    val snapPx = with(density) { SNAP_DISTANCE.toPx() }

    fun rowTops(tracks: List<Track>): List<Pair<Float, Float>> {
        var y = rulerPx + gapPx
        return tracks.map { t ->
            val h = with(density) { rowHeight(t, t.id == mainTrackId).toPx() }
            (y to h).also { y += h + gapPx }
        }
    }

    Row(modifier) {
        // Track headers: lock and mute per track, aligned with the canvas rows.
        Column(Modifier.width(HEADER).fillMaxHeight().background(colors.surfaceContainer)) {
            Spacer(Modifier.height(RULER + GAP))
            doc.timeline.tracks.forEach { track ->
                Row(
                    Modifier.height(rowHeight(track, track.id == mainTrackId)).width(HEADER),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (track.locked) "🔒" else "🔓",
                        Modifier.clickable { actions.toggleLock(track) }.width(24.dp),
                        fontSize = 13.sp,
                    )
                    Text(
                        if (track.muted) "🔇" else "🔊",
                        Modifier.clickable { actions.toggleMute(track) }.width(24.dp),
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(GAP))
            }
        }

        Box(Modifier.fillMaxSize()) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val doc0 = currentDoc
                        val pps0 = currentPps
                        val playhead0 = currentPlayhead
                        val centerX = size.width / 2f
                        fun xToUs(x: Float): Long = playhead0 + ((x - centerX) / pps0 * 1_000_000f).toLong()
                        fun usToX(t: Long): Float = centerX + (t - playhead0) / 1_000_000f * pps0
                        fun pxToUs(px: Float): Long = (px / pps0 * 1_000_000f).toLong()

                        val tops = rowTops(doc0.timeline.tracks)
                        val hit: Hit? = doc0.timeline.tracks.withIndex().firstNotNullOfOrNull { (i, track) ->
                            val (top, h) = tops[i]
                            if (down.position.y !in top..(top + h)) return@firstNotNullOfOrNull null
                            track.clips.firstNotNullOfOrNull { c ->
                                val l = usToX(c.startUs)
                                val r = usToX(c.endUs)
                                val selected = c.id == currentSelected
                                val x = down.position.x
                                when {
                                    selected && abs(x - l) <= handlePx -> Hit(track, c, Zone.START, track.id == mainTrackId)
                                    selected && abs(x - r) <= handlePx -> Hit(track, c, Zone.END, track.id == mainTrackId)
                                    x in l..r -> Hit(track, c, Zone.BODY, track.id == mainTrackId)
                                    else -> null
                                }
                            }
                        }

                        val slop = viewConfiguration.touchSlop
                        val phase = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) return@withTimeoutOrNull Phase.ZOOM
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Phase.TAP
                                if (!c.pressed) return@withTimeoutOrNull Phase.TAP
                                if ((c.position - down.position).getDistance() > slop) return@withTimeoutOrNull Phase.DRAG
                            }
                            @Suppress("UNREACHABLE_CODE")
                            Phase.TAP
                        } ?: Phase.LONG_PRESS

                        when (phase) {
                            Phase.TAP -> actions.select(hit?.clip?.id)

                            Phase.ZOOM -> while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.none { it.pressed }) break
                                val z = ev.calculateZoom()
                                if (z != 1f) actions.zoom(z)
                                ev.changes.forEach { it.consume() }
                            }

                            Phase.DRAG -> {
                                val before = actions.snapshot() ?: return@awaitEachGesture
                                val selectedHit = hit?.takeIf { it.clip.id == currentSelected && !it.track.locked }
                                val targets = Snapping.targets(before.timeline, playhead0, selectedHit?.clip?.id)
                                val threshold = pxToUs(snapPx)
                                var snapped = false
                                var edited = false
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    val dxUs = pxToUs(c.position.x - down.position.x)
                                    if (selectedHit == null) {
                                        actions.seek(playhead0 - dxUs)
                                        continue
                                    }
                                    val clip = selectedHit.clip
                                    val edge = when (selectedHit.zone) {
                                        Zone.START -> clip.startUs + dxUs
                                        Zone.END -> clip.endUs + dxUs
                                        Zone.BODY -> clip.startUs + dxUs
                                    }
                                    val snap = Snapping.snap(edge, targets, threshold)
                                    if ((snap != null) != snapped) {
                                        snapped = snap != null
                                        if (snapped) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    val delta = (snap ?: edge) - when (selectedHit.zone) {
                                        Zone.END -> clip.endUs
                                        else -> clip.startUs
                                    }
                                    edited = true
                                    when (selectedHit.zone) {
                                        Zone.START -> actions.previewEdit { Edits.trimStart(before.timeline, clip.id, delta) }
                                        Zone.END -> actions.previewEdit { Edits.trimEnd(before.timeline, clip.id, delta) }
                                        Zone.BODY -> if (!selectedHit.isMain) {
                                            actions.previewEdit { Edits.move(before.timeline, clip.id, clip.startUs + delta) }
                                        } else {
                                            actions.seek(playhead0 - dxUs)
                                        }
                                    }
                                }
                                if (edited) actions.commitDrag(before)
                            }

                            Phase.LONG_PRESS -> {
                                if (hit == null || !hit.isMain || hit.track.locked) return@awaitEachGesture
                                val before = actions.snapshot() ?: return@awaitEachGesture
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                actions.select(hit.clip.id)
                                val others = hit.track.sortedClips.filter { it.id != hit.clip.id }
                                var index = hit.track.sortedClips.indexOf(hit.clip)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    val t = xToUs(c.position.x)
                                    val newIndex = others.count { (it.startUs + it.endUs) / 2 < t }
                                    if (newIndex != index) {
                                        index = newIndex
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        actions.previewEdit { Edits.reorder(before.timeline, hit.clip.id, newIndex) }
                                    }
                                }
                                actions.commitDrag(before)
                            }
                        }
                    }
                },
            ) {
                if (thumbnailVersion < 0) return@Canvas // read so the canvas redraws when thumbnails arrive
                val centerX = size.width / 2f
                fun usToX(t: Long): Float = centerX + (t - playheadUs) / 1_000_000f * pxPerSecond

                drawRuler(playheadUs, pxPerSecond, rulerPx, colors.onSurfaceVariant, measurer)

                val tops = rowTops(doc.timeline.tracks)
                doc.timeline.tracks.forEachIndexed { i, track ->
                    val (top, h) = tops[i]
                    val isMain = track.id == mainTrackId
                    drawRect(colors.surfaceContainerLow, Offset(0f, top), Size(size.width, h))
                    track.clips.forEach { clip ->
                        val l = usToX(clip.startUs)
                        val r = usToX(clip.endUs)
                        if (r < 0 || l > size.width) return@forEach
                        val base = when (track.kind) {
                            TrackKind.VIDEO -> Color(0xFF3A3F55)
                            TrackKind.AUDIO -> Color(0xFF1F5F4A)
                            TrackKind.SUBTITLE, TrackKind.TEXT -> Color(0xFF6A4A1F)
                            TrackKind.OVERLAY -> Color(0xFF4A2F6A)
                        }
                        val corner = CornerRadius(6f, 6f)
                        drawRoundRect(base.copy(alpha = if (track.muted) 0.4f else 1f), Offset(l, top), Size(r - l, h), corner)
                        // Color tag (P2-17): a stripe along the clip's top edge.
                        clip.tag?.let { drawRect(Color(it), Offset(l, top), Size(r - l, 6f)) }
                        // Linked to a main-track clip (P2-17b): a small anchor at the clip's start.
                        if (clip.anchorId != null && r - l > 20f) {
                            drawText(measurer, "⚓", topLeft = Offset(l + 2f, top + h - 18f), style = TextStyle(color = Color.White, fontSize = 10.sp))
                        }
                        // Transition marker at the cut (P2-11): white diamond on the clip's out edge.
                        if (clip.transitionOut != null) {
                            val cy = top + h / 2f
                            rotate(45f, pivot = Offset(r, cy)) {
                                drawRect(Color.White, Offset(r - 9f, cy - 9f), Size(18f, 18f))
                                drawRect(Color(0xFF3A3F55), Offset(r - 5f, cy - 5f), Size(10f, 10f))
                            }
                        }
                        val media = doc.mediaById(clip.mediaId)
                        if (isMain && media != null) {
                            clipRect(l, top, r, top + h) {
                                // Square tiles with the frame center-cropped (CapCut / VN style), so frames are
                                // never stretched whatever the source's shape or rotation.
                                val tileW = h
                                var x = l
                                if (x + tileW < 0f) x += kotlin.math.floor(-x / tileW) * tileW
                                while (x < r && x < size.width) {
                                    val sourceUs = clip.sourceAt(clip.startUs + ((x - l) / pxPerSecond * 1_000_000f).toLong())
                                    thumbnails.get(media, sourceUs)?.let { bmp ->
                                        val side = minOf(bmp.width, bmp.height)
                                        drawImage(
                                            bmp.asImageBitmap(),
                                            srcOffset = IntOffset((bmp.width - side) / 2, (bmp.height - side) / 2),
                                            srcSize = IntSize(side, side),
                                            dstOffset = IntOffset(x.toInt(), top.toInt()),
                                            dstSize = IntSize(tileW.toInt(), h.toInt()),
                                        )
                                    }
                                    x += tileW
                                }
                            }
                        } else {
                            if (track.kind == TrackKind.AUDIO && media != null) {
                                waveforms.get(media)?.let { wf ->
                                    drawWaveform(wf, clip, l, r, top, h, pxPerSecond)
                                }
                                drawVolumeEnvelope(clip, l, r, top, h, pxPerSecond)
                            }
                            val label = when {
                                Captions.isCaption(clip) -> Captions.displayText(doc, track.id, clip).ifBlank { "Caption" }
                                Titles.isTitle(clip) -> "T  " + Titles.style(doc, clip).text.ifBlank { "Title" }
                                else -> media?.displayName ?: "Missing media"
                            }
                            if (r - l > 24f) {
                                drawText(
                                    measurer, label,
                                    topLeft = Offset(maxOf(l, 0f) + 6f, top + 4f),
                                    style = TextStyle(color = Color.White, fontSize = 11.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    size = Size((r - maxOf(l, 0f) - 12f).coerceAtLeast(1f), h - 8f),
                                )
                            }
                        }
                        if (clip.id == selectedClipId) {
                            drawRoundRect(Color.White, Offset(l, top), Size(r - l, h), corner, style = Stroke(3f))
                            drawRect(Color.White, Offset(l, top), Size(handlePx / 2, h))
                            drawRect(Color.White, Offset(r - handlePx / 2, top), Size(handlePx / 2, h))
                            // Keyframe ticks (P2-02): small diamonds along the bottom edge.
                            for (k in clip.props.keyframeTimes) {
                                if (k < clip.sourceStartUs || k > clip.sourceEndUs) continue
                                val kx = usToX(clip.timelineAt(k))
                                val ky = top + h - 7f
                                rotate(45f, pivot = Offset(kx, ky)) {
                                    drawRect(Color(0xFFFFD54F), Offset(kx - 4f, ky - 4f), Size(8f, 8f))
                                }
                            }
                        }
                    }
                }
                // Markers (P2-17): a flag on the ruler and a thin line through the tracks.
                for (m in doc.timeline.markers) {
                    val mx = usToX(m.timeUs)
                    if (mx < -40f || mx > size.width + 40f) continue
                    val mc = Color(m.color)
                    drawLine(mc.copy(alpha = 0.5f), Offset(mx, rulerPx), Offset(mx, size.height), strokeWidth = 2f)
                    drawRect(mc, Offset(mx, 2f), Size(14f, 10f))
                    drawLine(mc, Offset(mx, 2f), Offset(mx, rulerPx), strokeWidth = 2f)
                    if (m.label.isNotEmpty()) {
                        drawText(measurer, m.label, topLeft = Offset(mx + 16f, 0f), style = TextStyle(color = mc, fontSize = 9.sp), maxLines = 1)
                    }
                }
                // Fixed center playhead.
                drawLine(Color.White, Offset(centerX, 0f), Offset(centerX, size.height), strokeWidth = 4f)
            }
        }
    }
}

/**
 * Volume envelope on audio lanes (P2-07): keyed volume x fades as a yellow line, 0 at the bottom and
 * [MAX_ENVELOPE_GAIN] at the top, so fades read as ramps and keyframes as slopes.
 */
private fun DrawScope.drawVolumeEnvelope(clip: Clip, l: Float, r: Float, top: Float, h: Float, pxPerSecond: Float) {
    if (clip.audio.fadeInUs == 0L && clip.audio.fadeOutUs == 0L && !clip.props.volume.isAnimated && clip.props.volume.value == 1f) return
    val from = maxOf(l, 0f)
    val to = minOf(r, size.width)
    if (to <= from) return
    val path = Path()
    var x = from
    while (true) {
        val local = ((x - l) / pxPerSecond * 1_000_000f).toLong().coerceIn(0, clip.durationUs)
        val gain = clip.props.volume.at(clip.sourceAt(clip.startUs + local)) *
            AudioMath.fadeGain(local, clip.durationUs, clip.audio.fadeInUs, clip.audio.fadeOutUs)
        val y = top + h - (gain / MAX_ENVELOPE_GAIN).coerceIn(0f, 1f) * (h - 4f) - 2f
        if (x == from) path.moveTo(x, y) else path.lineTo(x, y)
        if (x >= to) break
        x = minOf(x + 4f, to)
    }
    drawPath(path, Color(0xFFFFD54F), style = Stroke(2f))
}

private const val MAX_ENVELOPE_GAIN = 2f

/** Ruler with ticks spaced at least ~64 px apart, labelled in seconds. */
private fun DrawScope.drawRuler(
    playheadUs: Long,
    pxPerSecond: Float,
    heightPx: Float,
    color: Color,
    measurer: androidx.compose.ui.text.TextMeasurer,
) {
    val steps = floatArrayOf(0.1f, 0.25f, 0.5f, 1f, 2f, 5f, 10f, 30f, 60f, 300f)
    val step = steps.firstOrNull { it * pxPerSecond >= 64f } ?: steps.last()
    val centerX = size.width / 2f
    val leftSec = playheadUs / 1_000_000f - centerX / pxPerSecond
    var s = (kotlin.math.floor(leftSec / step) * step).coerceAtLeast(0f)
    while (true) {
        val x = centerX + (s - playheadUs / 1_000_000f) * pxPerSecond
        if (x > size.width) break
        drawLine(color, Offset(x, heightPx * 0.5f), Offset(x, heightPx), strokeWidth = 1.5f)
        val label = if (step < 1f) "%.2f".format(s) else "%d:%02d".format(s.toInt() / 60, s.toInt() % 60)
        drawText(measurer, label, topLeft = Offset(x + 3f, 0f), style = TextStyle(color = color, fontSize = 9.sp))
        s += step
    }
}

/** Peak bars every 3 px across the visible part of an audio clip, mirrored around the lane's middle. */
private fun DrawScope.drawWaveform(wf: Waveform, clip: Clip, l: Float, r: Float, top: Float, h: Float, pxPerSecond: Float) {
    val step = 3f
    val usPerPx = 1_000_000f / pxPerSecond
    val mid = top + h / 2f
    val color = Color(0xFF7FE0B8)
    var x = maxOf(l, 0f)
    val end = minOf(r, size.width)
    while (x < end) {
        // Timeline pixels map to source time through the clip's speed.
        val t = clip.startUs + ((x - l) * usPerPx).toLong()
        val from = clip.sourceAt(t)
        val peak = wf.peak(from, maxOf(from + 1, clip.sourceAt(t + (step * usPerPx).toLong())))
        val half = maxOf(0.5f, peak * (h / 2f - 2f))
        drawRect(color, Offset(x, mid - half), Size(step - 1f, half * 2f))
        x += step
    }
}
