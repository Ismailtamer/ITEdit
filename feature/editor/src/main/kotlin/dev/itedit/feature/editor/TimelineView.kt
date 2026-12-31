package dev.itedit.feature.editor

import android.os.SystemClock
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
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
import dev.itedit.core.project.Beats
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** Callbacks from the timeline to the view model. Drags preview against [ProjectDocument] snapshots. */
interface TimelineActions {
    fun seek(timeUs: Long)
    fun setZoom(pxPerSecond: Float)
    fun select(clipId: String?)
    fun snapshot(): ProjectDocument?
    fun previewEdit(edit: (Timeline) -> Timeline)
    fun commitDrag(before: ProjectDocument)
    fun toggleLock(track: Track)
    fun toggleMute(track: Track)
    /** A lane header's +: add an element of the lane's kind to that lane. */
    fun addTo(track: Track)
    fun addTrack(kind: TrackKind)
    fun removeTrack(track: Track)
    /** Lane menu: pick every clip on [track], or on all lanes when null. */
    fun selectClips(track: Track?) {}
    /** Lane menu: delete the picked clips. */
    fun deletePicked() {}
    /** Long-press on a clip (P3-06b): open its quick actions. */
    fun more(clipId: String) {}
    /** Double-tap on a selected clip's edge: send it to the end (right edge) or the start (left edge) of the timeline. */
    fun moveToEdge(clipId: String, toEnd: Boolean) {}
    /** Double-tap on a clip's body: open its editor. */
    fun edit(clipId: String) {}
    /** Tap on a clip: pause when playing, resume when paused (a long press leaves playback alone). */
    fun togglePlay() {}
}

private val SELECT_AMBER = Color(0xFFE0A526)

/** Selection frame: cyan stands out on every lane colour, thumbnail and theme (amber is the multi-select colour). */
private val SELECT_FRAME = Color(0xFF00E5FF)
private val RULER = 20.dp
private val MAIN_ROW = 60.dp
private val LANE_ROW = 34.dp
private val GAP = 4.dp
private val HEADER = 64.dp
private val ADD_LANE_ROW = 36.dp
private val HANDLE = 14.dp
private val SNAP_DISTANCE = 10.dp

/** Preview seeks while scrubbing or flinging are spaced this far apart; the timeline itself moves every frame. */
private const val SEEK_INTERVAL_MS = 40L

private fun rowHeight(track: Track, isMain: Boolean): Dp = if (isMain) MAIN_ROW else LANE_ROW

private enum class Phase { TAP, DRAG, ZOOM, LONG_PRESS }
private enum class Zone { START, END, BODY }
private data class Hit(val track: Track, val clip: Clip, val zone: Zone, val isMain: Boolean)

/**
 * What the timeline shows while a finger (or a fling) owns it. Read only while drawing, so scrolling and
 * pinching redraw the canvas without recomposing the editor; the view model hears about it at a lower rate.
 */
private class ViewState {
    /** A scrub, fling or pinch is in progress. */
    var active by mutableStateOf(false)
    /** Just ended: keep showing [us]/[pps] until the view model's state catches up, so nothing jumps back. */
    var holding by mutableStateOf(false)
    var us by mutableLongStateOf(0L)
    var pps by mutableFloatStateOf(1f)
    var scrollY by mutableFloatStateOf(0f)
    var maxScrollY = 0f
    var fling: Job? = null
    /** Bumped when a touch takes over from a fling, so the cancelled fling doesn't hand the view back. */
    var flingGen = 0
    var lastSeekMs = 0L
}

/**
 * Canvas timeline with a fixed center playhead (docs/UX.md). Drag empty space to scrub (with fling), drag
 * up/down to scroll lanes, pinch to zoom, tap to select, drag a selected clip's edges to trim, drag a selected
 * lane clip to move, long-press a main-track clip to reorder. Snaps to clip edges and the playhead with a
 * haptic tick. Lane headers show what each lane holds; tap one to add that kind of element there.
 */
@Composable
fun TimelineView(
    doc: ProjectDocument,
    /** Read while drawing and in gestures only, so playback redraws the canvas without recomposing the editor. */
    playheadUs: () -> Long,
    pxPerSecond: Float,
    selectedClipId: String?,
    thumbnails: ThumbnailCache,
    waveforms: WaveformCache,
    /** Bumped when thumbnails or waveforms finish loading. Read while drawing only, so loads just redraw. */
    thumbnailVersion: () -> Int,
    actions: TimelineActions,
    /** Width of the clip area in px, for "fit to width". */
    onWidth: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Multi-select mode: the picked clips (null when off). Taps and long-presses then toggle clips. */
    multiSelected: Set<String>? = null,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val colors = MaterialTheme.colorScheme
    val mainTrackId = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val view = remember { ViewState() }
    // Draw runs every frame while scrubbing: look media up in a map, not by scanning the list per clip.
    val mediaIndex = remember(doc.media) { doc.media.associateBy { it.id } }

    val currentDoc by rememberUpdatedState(doc)
    val currentPps by rememberUpdatedState(pxPerSecond)
    val currentSelected by rememberUpdatedState(selectedClipId)
    val currentMulti by rememberUpdatedState(multiSelected)

    // Hand the view back to the view model once it shows what the gesture left behind (or after a moment).
    LaunchedEffect(view.holding) {
        if (view.holding) {
            withTimeoutOrNull(400) { snapshotFlow { playheadUs() == view.us && currentPps == view.pps }.first { it } }
            view.holding = false
        }
    }

    val rulerPx = with(density) { RULER.toPx() }
    val gapPx = with(density) { GAP.toPx() }
    val handlePx = with(density) { HANDLE.toPx() }
    val snapPx = with(density) { SNAP_DISTANCE.toPx() }
    val addLanePx = with(density) { ADD_LANE_ROW.toPx() }

    fun rowTops(tracks: List<Track>): List<Pair<Float, Float>> {
        var y = rulerPx + gapPx
        return tracks.map { t ->
            val h = with(density) { rowHeight(t, t.id == mainTrackId).toPx() }
            (y to h).also { y += h + gapPx }
        }
    }

    /** Same clamping and frame snapping as the view model, so the held view matches what it settles on. */
    fun clampUs(t: Long): Long = currentDoc.timeline.let { it.frameRate.snap(t.coerceIn(0, it.durationUs)) }

    fun seekThrottled(t: Long, force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (force || now - view.lastSeekMs >= SEEK_INTERVAL_MS) {
            view.lastSeekMs = now
            actions.seek(t)
        }
    }

    fun release() {
        view.active = false
        view.holding = true
    }

    Row(modifier) {
        // Lane headers: what the lane holds, tap to add one, long-press or ⋮ for lane options.
        Column(Modifier.width(HEADER).fillMaxHeight().background(colors.surfaceContainer)) {
            Spacer(Modifier.height(RULER + GAP))
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                Column(Modifier.offset { IntOffset(0, -view.scrollY.roundToInt()) }) {
                    doc.timeline.tracks.forEach { track ->
                        TrackHeader(track, isMain = track.id == mainTrackId, actions)
                        Spacer(Modifier.height(GAP))
                    }
                    AddLaneButton(actions)
                }
            }
        }

        var lastBodyTap by remember { mutableStateOf<Pair<String, Long>?>(null) }
        var lastBodyTapPlayed = false
        var lastEdgeTap by remember { mutableStateOf<Triple<String, Zone, Long>?>(null) }
        Box(Modifier.fillMaxSize()) {
            Canvas(
                Modifier.fillMaxSize().onSizeChanged { onWidth(it.width.toFloat()) }.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // A touch stops a running fling where it is.
                        val flinging = view.fling?.isActive == true
                        if (flinging) {
                            view.flingGen++
                            view.fling?.cancel()
                            actions.seek(view.us)
                            release()
                        }
                        val doc0 = currentDoc
                        val pps0 = if (view.active || view.holding) view.pps else currentPps
                        val playhead0 = if (view.active || view.holding) view.us else playheadUs()
                        val centerX = size.width / 2f
                        fun xToUs(x: Float): Long = playhead0 + ((x - centerX) / pps0 * 1_000_000f).toLong()
                        fun usToX(t: Long): Float = centerX + (t - playhead0) / 1_000_000f * pps0
                        fun pxToUs(px: Float): Long = (px / pps0 * 1_000_000f).toLong()

                        val tops = rowTops(doc0.timeline.tracks)
                        val contentY = down.position.y + view.scrollY
                        val hit: Hit? = if (down.position.y < rulerPx) null else doc0.timeline.tracks.withIndex().firstNotNullOfOrNull { (i, track) ->
                            val (top, h) = tops[i]
                            if (contentY !in top..(top + h)) return@firstNotNullOfOrNull null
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
                        var slopDelta = Offset.Zero
                        val phase = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) return@withTimeoutOrNull Phase.ZOOM
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Phase.TAP
                                if (!c.pressed) return@withTimeoutOrNull Phase.TAP
                                slopDelta = c.position - down.position
                                if (slopDelta.getDistance() > slop) return@withTimeoutOrNull Phase.DRAG
                            }
                            @Suppress("UNREACHABLE_CODE")
                            Phase.TAP
                        } ?: Phase.LONG_PRESS

                        when (phase) {
                            Phase.TAP -> if (!flinging) {
                                // Edge = within the handle width of a clip's start/end, selected or not.
                                val edgeZone = hit?.let {
                                    when {
                                        abs(down.position.x - usToX(it.clip.endUs)) <= handlePx -> Zone.END
                                        abs(down.position.x - usToX(it.clip.startUs)) <= handlePx -> Zone.START
                                        else -> null
                                    }
                                }
                                val edge = hit?.takeIf { edgeZone != null && !it.track.locked }?.copy(zone = edgeZone!!)
                                val last = lastEdgeTap
                                if (edge != null && last != null && last.first == edge.clip.id && last.second == edge.zone &&
                                    down.uptimeMillis - last.third <= viewConfiguration.doubleTapTimeoutMillis
                                ) {
                                    lastEdgeTap = null
                                    actions.moveToEdge(edge.clip.id, toEnd = edge.zone == Zone.END)
                                } else {
                                    lastEdgeTap = edge?.let { Triple(it.clip.id, it.zone, down.uptimeMillis) }
                                    val body = lastBodyTap
                                    if (hit != null && edge == null && body != null && body.first == hit.clip.id &&
                                        down.uptimeMillis - body.second <= viewConfiguration.doubleTapTimeoutMillis
                                    ) {
                                        lastBodyTap = null
                                        if (lastBodyTapPlayed) actions.togglePlay() // undo the first tap's play/pause
                                        actions.edit(hit.clip.id)
                                    } else {
                                        lastBodyTap = hit?.takeIf { edge == null }?.let { it.clip.id to down.uptimeMillis }
                                        // First tap on an unselected clip only selects; play/pause starts once it is selected.
                                        lastBodyTapPlayed = hit != null && edge == null && hit.clip.id == currentSelected
                                        actions.select(hit?.clip?.id)
                                        if (lastBodyTapPlayed) actions.togglePlay()
                                    }
                                }
                            }

                            Phase.ZOOM -> {
                                view.us = playhead0
                                view.pps = pps0
                                view.active = true
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if (ev.changes.none { it.pressed }) break
                                    val z = ev.calculateZoom()
                                    if (z != 1f) {
                                        view.pps = (view.pps * z).coerceIn(EditorViewModel.MIN_PX_PER_S, EditorViewModel.MAX_PX_PER_S)
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                                actions.setZoom(view.pps)
                                release()
                            }

                            Phase.DRAG -> {
                                val selectedHit = hit?.takeIf { it.clip.id == currentSelected && !it.track.locked }
                                val scrub = selectedHit == null || (selectedHit.zone == Zone.BODY && selectedHit.isMain)
                                if (scrub && abs(slopDelta.y) > abs(slopDelta.x)) {
                                    // Vertical: scroll the lanes.
                                    val scroll0 = view.scrollY
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume()
                                        view.scrollY = (scroll0 - (c.position.y - down.position.y)).coerceIn(0f, view.maxScrollY)
                                    }
                                    return@awaitEachGesture
                                }
                                if (scrub) {
                                    // Scrub: the canvas follows the finger every frame, then flings.
                                    view.us = playhead0
                                    view.pps = pps0
                                    view.active = true
                                    val tracker = VelocityTracker()
                                    tracker.addPosition(down.uptimeMillis, down.position)
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume()
                                        tracker.addPosition(c.uptimeMillis, c.position)
                                        view.us = clampUs(playhead0 - pxToUs(c.position.x - down.position.x))
                                        seekThrottled(view.us)
                                    }
                                    val vx = tracker.calculateVelocity().x
                                    if (abs(vx) < MIN_FLING_PX_PER_S) {
                                        seekThrottled(view.us, force = true)
                                        release()
                                        return@awaitEachGesture
                                    }
                                    val gen = view.flingGen
                                    val from = view.us
                                    view.fling = scope.launch {
                                        try {
                                            AnimationState(0f, vx).animateDecay(decay) {
                                                val raw = from - pxToUs(value)
                                                view.us = clampUs(raw)
                                                seekThrottled(view.us)
                                                if (raw < 0 || raw > currentDoc.timeline.durationUs) cancelAnimation()
                                            }
                                        } finally {
                                            if (gen == view.flingGen) {
                                                actions.seek(view.us)
                                                release()
                                            }
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                val before = actions.snapshot() ?: return@awaitEachGesture
                                val targets = Snapping.targets(before.timeline, playhead0, selectedHit!!.clip.id)
                                val threshold = pxToUs(snapPx)
                                var snapped = false
                                var edited = false
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    val dxUs = pxToUs(c.position.x - down.position.x)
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
                                        Zone.BODY -> actions.previewEdit { Edits.move(before.timeline, clip.id, clip.startUs + delta) }
                                    }
                                }
                                if (edited) actions.commitDrag(before)
                            }

                            Phase.LONG_PRESS -> {
                                if (hit == null) return@awaitEachGesture
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (currentMulti != null) {
                                    actions.select(hit.clip.id) // toggles in multi-select
                                    return@awaitEachGesture
                                }
                                actions.select(hit.clip.id)
                                // Lanes: drag to move the clip in time and onto other lanes of its kind (snapping to clip
                                // edges and the lane's start/end); let go without moving for quick actions.
                                if (!hit.isMain && !hit.track.locked) {
                                    val before = actions.snapshot() ?: return@awaitEachGesture
                                    val targets = Snapping.targets(before.timeline, playhead0, hit.clip.id)
                                    val threshold = pxToUs(snapPx)
                                    val grabUs = xToUs(down.position.x) - hit.clip.startUs
                                    val dur = hit.clip.durationUs
                                    var moved = false
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume()
                                        if (!moved && (c.position - down.position).getDistance() <= slop) continue
                                        val raw = (xToUs(c.position.x) - grabUs).coerceAtLeast(0L)
                                        val start = Snapping.snap(raw, targets, threshold) ?: Snapping.snap(raw + dur, targets, threshold)?.let { it - dur } ?: raw
                                        val y = c.position.y + view.scrollY
                                        val lane = before.timeline.tracks.withIndex().firstOrNull { (i, t) ->
                                            y in tops[i].first..(tops[i].first + tops[i].second) && t.kind == hit.track.kind && !t.locked
                                        }?.value ?: hit.track
                                        moved = true
                                        actions.previewEdit { Edits.moveShoving(before.timeline, hit.clip.id, start.coerceAtLeast(0L), lane.id) }
                                    }
                                    actions.commitDrag(before)
                                    if (!moved) actions.more(hit.clip.id)
                                    return@awaitEachGesture
                                }
                                if (!hit.isMain || hit.track.locked) {
                                    actions.more(hit.clip.id)
                                    return@awaitEachGesture
                                }
                                val before = actions.snapshot() ?: return@awaitEachGesture
                                var moved = false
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
                                        moved = true
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        actions.previewEdit { Edits.reorder(before.timeline, hit.clip.id, newIndex) }
                                    }
                                }
                                actions.commitDrag(before)
                                if (!moved) actions.more(hit.clip.id)
                            }
                        }
                    }
                },
            ) {
                if (thumbnailVersion() < 0) return@Canvas // read so the canvas redraws when thumbnails arrive
                val owned = view.active || view.holding
                val playheadNow = if (owned) view.us else playheadUs()
                val pxPerSecond = if (owned) view.pps else currentPps
                val centerX = size.width / 2f
                fun usToX(t: Long): Float = centerX + (t - playheadNow) / 1_000_000f * pxPerSecond

                val tops = rowTops(doc.timeline.tracks)
                val contentBottom = (tops.lastOrNull()?.let { it.first + it.second } ?: rulerPx) + gapPx + addLanePx
                view.maxScrollY = (contentBottom - size.height).coerceAtLeast(0f)
                if (view.scrollY > view.maxScrollY) view.scrollY = view.maxScrollY
                val scrollY = view.scrollY

                clipRect(top = rulerPx) { translate(top = -scrollY) {
                doc.timeline.tracks.forEachIndexed { i, track ->
                    val (top, h) = tops[i]
                    if (top - scrollY > size.height || top + h - scrollY < rulerPx) return@forEachIndexed
                    val isMain = track.id == mainTrackId
                    drawRect(colors.surfaceContainerLow, Offset(0f, top), Size(size.width, h))
                    // Faint lane tint in the lane's color, and a hint on empty lanes (VN's "Tap to add ...").
                    // The lane holding the selected clip gets a strong tint and edge lines so it stands out.
                    val laneSelected = selectedClipId != null && track.clips.any { it.id == selectedClipId }
                    drawRect(TrackIcons.color(track.kind).copy(alpha = if (laneSelected) 0.30f else 0.08f), Offset(0f, top), Size(size.width, h))
                    if (laneSelected) {
                        drawRect(SELECT_AMBER, Offset(0f, top), Size(size.width, 3f))
                        drawRect(SELECT_AMBER, Offset(0f, top + h - 3f), Size(size.width, 3f))
                    }
                    if (track.clips.isEmpty()) {
                        drawText(
                            measurer, "Tap + to add ${TrackIcons.label(track.kind, isMain).lowercase()}",
                            topLeft = Offset(12f, top + h / 2f - 16f),
                            style = TextStyle(color = colors.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 11.sp), maxLines = 1,
                        )
                    }
                    track.clips.forEach { clip ->
                        val l = usToX(clip.startUs)
                        val r = usToX(clip.endUs)
                        val media = mediaIndex[clip.mediaId]
                        if (r < -size.width || l > size.width * 2) return@forEach
                        if (r < 0 || l > size.width) {
                            // Off screen but close: warm the thumbnail cache so a fling lands on pictures.
                            if (isMain && media != null) forEachTile(clip, l, r, h, pxPerSecond) { _, sourceUs -> thumbnails.get(media, sourceUs) }
                            return@forEach
                        }
                        val base = TrackIcons.color(track.kind)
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
                        // Head transition (N-34): the same diamond on the in edge.
                        if (clip.transitionHead != null) {
                            val cy = top + h / 2f
                            rotate(45f, pivot = Offset(l, cy)) {
                                drawRect(Color.White, Offset(l - 9f, cy - 9f), Size(18f, 18f))
                                drawRect(Color(0xFF3A3F55), Offset(l - 5f, cy - 5f), Size(10f, 10f))
                            }
                        }
                        if (isMain && media != null) {
                            clipRect(l, top, r, top + h) {
                                // Square tiles with the frame center-cropped (CapCut / VN style), so frames are
                                // never stretched whatever the source's shape or rotation.
                                val tileW = h
                                forEachTile(clip, l, r, tileW, pxPerSecond) { x, sourceUs ->
                                    val exact = thumbnails.get(media, sourceUs)
                                    // Tiles off screen only warm the cache; on screen a nearby frame stands in until
                                    // the exact one loads.
                                    if (x + tileW >= 0f && x < size.width) {
                                        (exact ?: thumbnails.nearest(media, sourceUs))?.let { bmp ->
                                            val side = minOf(bmp.width, bmp.height)
                                            drawImage(
                                                bmp.asImageBitmap(),
                                                srcOffset = IntOffset((bmp.width - side) / 2, (bmp.height - side) / 2),
                                                srcSize = IntSize(side, side),
                                                dstOffset = IntOffset(x.toInt(), top.toInt()),
                                                dstSize = IntSize(tileW.toInt(), h.toInt()),
                                            )
                                        }
                                    }
                                }
                                // Sound under the frames: the waveform in the lower third on a dark band, so thumbnails
                                // stay readable above it and Split points are visible without separating the audio.
                                if (media.audioSampleRate > 0) waveforms.get(media)?.let { wf ->
                                    val bandH = h * 0.34f
                                    val bandTop = top + h - bandH - 3f
                                    drawRect(Color.Black.copy(alpha = 0.45f), Offset(l, bandTop), Size(r - l, bandH))
                                    drawWaveform(wf, clip, l, r, bandTop, bandH, pxPerSecond)
                                }
                                // Cinema Reel film edges: dark rails with small sprocket holes, drawn only for the visible span
                                // (a few dozen rects) and thin enough that the thumbnails stay readable.
                                val edge = (h * 0.1f).coerceIn(3f, 7f)
                                drawRect(Color.Black.copy(alpha = 0.6f), Offset(l, top), Size(r - l, edge))
                                drawRect(Color.Black.copy(alpha = 0.6f), Offset(l, top + h - edge), Size(r - l, edge))
                                val hole = edge * 0.5f
                                var hx = l + edge
                                if (hx < 0f) hx += kotlin.math.ceil(-hx / (edge * 3f)) * edge * 3f // holes move with the clip
                                val end = minOf(r, size.width) - edge
                                while (hx < end) {
                                    drawRect(Color.White.copy(alpha = 0.35f), Offset(hx, top + (edge - hole) / 2f), Size(hole, hole))
                                    drawRect(Color.White.copy(alpha = 0.35f), Offset(hx, top + h - edge + (edge - hole) / 2f), Size(hole, hole))
                                    hx += edge * 3f
                                }
                            }
                        } else {
                            if (track.kind == TrackKind.VIDEO && media != null && media.audioSampleRate > 0) {
                                // Overlay video lane: waveform along the bottom of the lane, same split look as the main track.
                                waveforms.get(media)?.let { wf ->
                                    val bandH = h * 0.4f
                                    drawRect(Color.Black.copy(alpha = 0.4f), Offset(l, top + h - bandH), Size(r - l, bandH))
                                    drawWaveform(wf, clip, l, r, top + h - bandH, bandH, pxPerSecond)
                                }
                            }
                            if (track.kind == TrackKind.AUDIO && media != null) {
                                waveforms.get(media)?.let { wf ->
                                    drawWaveform(wf, clip, l, r, top, h, pxPerSecond)
                                }
                                drawVolumeEnvelope(clip, l, r, top, h, pxPerSecond)
                            }
                            if (r - l > 24f) {
                                val label = when {
                                    Captions.isCaption(clip) -> Captions.displayText(doc, track.id, clip).ifBlank { "Caption" }
                                    Titles.isTitle(clip) -> Titles.style(doc, clip).let { st ->
                                        if (st.text.isBlank() && st.blocks.isNotEmpty()) "◆  " + st.blocks.first().shape.label else "T  " + st.text.ifBlank { "Title" }
                                    }
                                    else -> media?.displayName ?: "Missing media"
                                }
                                drawText(
                                    measurer, label,
                                    topLeft = Offset(maxOf(l, 0f) + 6f, top + 4f),
                                    style = TextStyle(color = Color.White, fontSize = 11.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    size = Size((minOf(r, size.width) - maxOf(l, 0f) - 12f).coerceAtLeast(1f), h - 8f),
                                )
                            }
                        }
                        if (multiSelected != null && clip.id in multiSelected) {
                            // Picked in multi-select: amber outline and a tick badge at the top-left.
                            drawRoundRect(SELECT_AMBER, Offset(l, top), Size(r - l, h), corner, style = Stroke(4f))
                            val c = Offset(maxOf(l, 0f) + 10f, top + 10f)
                            drawCircle(SELECT_AMBER, 8f, c)
                            drawLine(Color.Black, c + Offset(-4f, 0f), c + Offset(-1f, 3f), 2.5f)
                            drawLine(Color.Black, c + Offset(-1f, 3f), c + Offset(4f, -3f), 2.5f)
                        }
                        if (clip.id == selectedClipId) {
                            drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(l, top), Size(r - l, h), corner, style = Stroke(6f))
                            drawRoundRect(SELECT_FRAME, Offset(l, top), Size(r - l, h), corner, style = Stroke(3.5f))
                            drawRect(SELECT_FRAME, Offset(l, top), Size(handlePx / 2, h))
                            drawRect(SELECT_FRAME, Offset(r - handlePx / 2, top), Size(handlePx / 2, h))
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
                } }

                drawRuler(playheadNow, pxPerSecond, rulerPx, colors.onSurfaceVariant, measurer)
                // Markers (P2-17): a flag on the ruler and a thin line through the tracks.
                for (m in doc.timeline.markers) {
                    val mx = usToX(m.timeUs)
                    if (mx < -40f || mx > size.width + 40f) continue
                    val mc = Color(m.color)
                    if (Beats.isBeat(m)) {
                        // Beat marks (N-03): a light tick, no flag or label, so a whole song stays readable.
                        drawLine(mc.copy(alpha = 0.25f), Offset(mx, rulerPx), Offset(mx, size.height), strokeWidth = 1.5f)
                        drawCircle(mc, 4f, Offset(mx, rulerPx - 5f))
                        continue
                    }
                    drawLine(mc.copy(alpha = 0.5f), Offset(mx, rulerPx), Offset(mx, size.height), strokeWidth = 2f)
                    drawRect(mc, Offset(mx, 2f), Size(14f, 10f))
                    drawLine(mc, Offset(mx, 2f), Offset(mx, rulerPx), strokeWidth = 2f)
                    if (m.label.isNotEmpty()) {
                        drawText(measurer, m.label, topLeft = Offset(mx + 16f, 0f), style = TextStyle(color = mc, fontSize = 10.sp), maxLines = 1)
                    }
                }
                // Fixed center playhead.
                // Cinema Reel: a soft accent glow under a bright core. Two strokes only, no blur, so scrolling stays smooth.
                drawLine(colors.primary.copy(alpha = 0.3f), Offset(centerX, 0f), Offset(centerX, size.height), strokeWidth = 14f)
                drawLine(Color.White, Offset(centerX, 0f), Offset(centerX, size.height), strokeWidth = 4f)
            }
        }
    }
}

/**
 * Calls [block] with the left x and source time of each square thumbnail tile of [clip] (spanning [l]..[r]) that
 * lies within one screen width either side of the visible area.
 */
private inline fun DrawScope.forEachTile(clip: Clip, l: Float, r: Float, tileW: Float, pxPerSecond: Float, block: (Float, Long) -> Unit) {
    var x = l
    if (x + tileW < -size.width) x += kotlin.math.floor((-size.width - x) / tileW) * tileW
    while (x < r && x < size.width * 2) {
        block(x, clip.sourceAt(clip.startUs + ((x - l) / pxPerSecond * 1_000_000f).toLong()))
        x += tileW
    }
}

/** Fling slower than this (px/s) just stops. */
private const val MIN_FLING_PX_PER_S = 300f

/** One lane header: the lane's kind with a +, plus lock/hidden badges. Tap adds; long-press or ⋮ for options. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackHeader(track: Track, isMain: Boolean, actions: TimelineActions) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val label = TrackIcons.label(track.kind, isMain)
    Box(Modifier.height(rowHeight(track, isMain)).width(HEADER)) {
        Row(
            Modifier.fillMaxSize().combinedClickable(
                onClickLabel = "Add $label",
                onClick = { actions.addTo(track) },
                onLongClick = { menu = true },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.padding(start = 6.dp).size(32.dp)) {
                Icon(
                    TrackIcons.of(track.kind), contentDescription = "Add $label",
                    Modifier.size(25.dp).align(Alignment.Center),
                    tint = if (track.muted) colors.onSurfaceVariant.copy(alpha = 0.5f) else TrackIcons.color(track.kind).let { if (isMain) colors.onSurface else lerp(it, Color.White, 0.35f) },
                )
                Icon(
                    TrackIcons.Add, contentDescription = null,
                    Modifier.size(14.dp).align(Alignment.BottomEnd).clip(CircleShape).background(colors.primary),
                    tint = colors.onPrimary,
                )
            }
            Column(Modifier.padding(start = 2.dp)) {
                if (track.locked) Icon(TrackIcons.Lock, "Locked", Modifier.size(11.dp), tint = colors.onSurfaceVariant)
                if (track.muted) Icon(TrackIcons.Hidden, "Hidden", Modifier.size(11.dp), tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            Text(
                "⋮", Modifier.clickable(onClickLabel = "$label lane options") { menu = true }.padding(horizontal = 4.dp),
                color = colors.onSurfaceVariant, fontSize = 14.sp,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Add ${label.lowercase()}") }, onClick = { menu = false; actions.addTo(track) })
            DropdownMenuItem(
                text = { Text(if (track.locked) "Unlock lane" else "Lock lane") },
                onClick = { menu = false; actions.toggleLock(track) },
            )
            DropdownMenuItem(
                text = { Text(if (track.muted) "Show lane" else "Hide lane") },
                onClick = { menu = false; actions.toggleMute(track) },
            )
            DropdownMenuItem(text = { Text("Select all in this lane") }, onClick = { menu = false; actions.selectClips(track) })
            DropdownMenuItem(text = { Text("Select all clips") }, onClick = { menu = false; actions.selectClips(null) })
            DropdownMenuItem(text = { Text("Delete selected") }, onClick = { menu = false; actions.deletePicked() })
            val newKind = if (track.kind == TrackKind.VIDEO) TrackKind.OVERLAY else track.kind
            DropdownMenuItem(
                text = { Text("New ${TrackIcons.label(newKind, false).lowercase()} lane") },
                onClick = { menu = false; actions.addTrack(newKind) },
            )
            if (!isMain) DropdownMenuItem(
                text = { Text("Remove lane") },
                enabled = track.clips.isEmpty() && !track.locked,
                onClick = { menu = false; actions.removeTrack(track) },
            )
        }
    }
}

/** "+ Lane" under the headers: a new video layer, audio, text or subtitle lane. */
@Composable
private fun AddLaneButton(actions: TimelineActions) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.height(ADD_LANE_ROW).width(HEADER)) {
        Row(
            Modifier.fillMaxSize().clickable(onClickLabel = "Add a lane") { menu = true }.padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(TrackIcons.Add, contentDescription = null, Modifier.size(16.dp), tint = colors.primary)
            Text("Lane", color = colors.primary, fontSize = 12.sp)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (kind in listOf(TrackKind.OVERLAY, TrackKind.AUDIO, TrackKind.TEXT, TrackKind.SUBTITLE)) {
                DropdownMenuItem(
                    text = { Text(TrackIcons.label(kind, false) + " lane") },
                    leadingIcon = { Icon(TrackIcons.of(kind), contentDescription = null, Modifier.size(20.dp)) },
                    onClick = { menu = false; actions.addTrack(kind) },
                )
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
    val steps = floatArrayOf(0.1f, 0.25f, 0.5f, 1f, 2f, 5f, 10f, 30f, 60f, 300f, 600f, 1800f, 3600f)
    val step = steps.firstOrNull { it * pxPerSecond >= 64f } ?: steps.last()
    val centerX = size.width / 2f
    val leftSec = playheadUs / 1_000_000f - centerX / pxPerSecond
    var s = (kotlin.math.floor(leftSec / step) * step).coerceAtLeast(0f)
    while (true) {
        val x = centerX + (s - playheadUs / 1_000_000f) * pxPerSecond
        if (x > size.width) break
        drawLine(color, Offset(x, heightPx * 0.5f), Offset(x, heightPx), strokeWidth = 1.5f)
        val label = if (step < 1f) "%.2f".format(s) else s.toInt().let { sec -> "${sec / 60}:${if (sec % 60 < 10) "0" else ""}${sec % 60}" }
        drawText(measurer, label, topLeft = Offset(x + 3f, 0f), style = TextStyle(color = color, fontSize = 10.sp))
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
