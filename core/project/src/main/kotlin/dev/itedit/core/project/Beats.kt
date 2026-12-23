package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Marker
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Find beats (N-03), offline from the cached waveform. Onset strength is the rise of the log peak envelope; tempo
 * comes from its autocorrelation with a soft prior around 120 BPM (fewer half/double-tempo picks); beats are
 * tracked with dynamic programming (Ellis 2007) so slight tempo drift is followed instead of a rigid grid.
 */
object Beats {
    /** Beat markers carry this label and colour so they can be told apart from (and cleared without) user markers. */
    const val LABEL = "♪"
    val COLOR = 0xFFE91E63.toInt()

    const val MIN_BPM = 60f
    const val MAX_BPM = 200f

    data class Result(val bpm: Float, val beatsUs: List<Long>)

    /** Beats in source time within [fromUs, toUs); null when the range is too short or has no rhythm. */
    fun detect(wf: Waveform, fromUs: Long, toUs: Long): Result? {
        val pps = wf.peaksPerSecond
        val a = (fromUs * pps / 1_000_000).toInt().coerceIn(0, wf.peaks.size)
        val b = (toUs * pps / 1_000_000).toInt().coerceIn(a, wf.peaks.size)
        val n = b - a
        val maxLag = (pps * 60f / MIN_BPM).roundToInt()
        val minLag = (pps * 60f / MAX_BPM).roundToInt().coerceAtLeast(1)
        if (n < maxLag * 2) return null

        val env = DoubleArray(n) { ln(1.0 + 100.0 * ((wf.peaks[a + it].toInt() and 0xFF) / 255.0)) }
        val onset = DoubleArray(n) { i -> if (i == 0) 0.0 else maxOf(0.0, env[i] - env[i - 1]) }
        val mean = onset.average()
        val sd = sqrt(onset.sumOf { (it - mean) * (it - mean) } / n)
        if (sd < 1e-6) return null
        for (i in onset.indices) onset[i] = onset[i] / sd

        // Tempo: weighted autocorrelation of the mean-removed onset curve.
        val centred = DoubleArray(n) { onset[it] - mean / sd }
        var bestLag = -1
        var bestScore = 0.0
        val scores = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag + 1) {
            var s = 0.0
            for (i in lag until n) s += centred[i] * centred[i - lag]
            scores[lag] = s / (n - lag)
        }
        for (lag in minLag..maxLag) {
            val bpm = 60.0 * pps / lag
            val prior = kotlin.math.exp(-0.5 * (ln(bpm / 120.0) / 0.5).let { it * it })
            val s = scores[lag] * prior
            if (s > bestScore) { bestScore = s; bestLag = lag }
        }
        if (bestLag < 0) return null
        // Parabolic refinement of the period.
        val l = bestLag
        val y0 = scores[l - 1].takeIf { l - 1 >= minLag } ?: scores[l]
        val y2 = scores[l + 1]
        val denom = y0 - 2 * scores[l] + y2
        val period = if (abs(denom) > 1e-12) l + 0.5 * (y0 - y2) / denom else l.toDouble()

        // Dynamic-programming beat tracking.
        val alpha = 100.0
        val score = DoubleArray(n)
        val back = IntArray(n) { -1 }
        for (t in 0 until n) {
            var best = 0.0
            var from = -1
            val lo = (t - 2 * period).roundToInt().coerceAtLeast(0)
            val hi = (t - period / 2).roundToInt()
            for (p in lo..hi) {
                if (p < 0) continue
                val r = ln((t - p) / period)
                val v = score[p] - alpha * r * r
                if (from < 0 || v > best) { best = v; from = p }
            }
            score[t] = onset[t] + if (from >= 0) maxOf(best, 0.0) else 0.0
            back[t] = if (from >= 0 && best > 0) from else -1
        }
        // Start from the best score in the last period, then walk back.
        val tailFrom = (n - period).roundToInt().coerceIn(0, n - 1)
        var t = (tailFrom until n).maxBy { score[it] }
        val frames = mutableListOf<Int>()
        while (t >= 0) { frames += t; t = back[t] }
        frames.reverse()
        if (frames.size < 4) return null
        val beats = frames.map { fromUs + (it.toLong() * 1_000_000 + pps / 2) / pps }
        return Result((60.0 * pps / period).toFloat(), beats)
    }

    /** Beat times of [clip] on the timeline (speed applied), keeping every [every]th beat (1 = all, 4 = bars). */
    fun onTimeline(clip: Clip, beatsUs: List<Long>, every: Int = 1): List<Long> =
        beatsUs.filter { it >= clip.sourceStartUs && it < clip.sourceEndUs }
            .filterIndexed { i, _ -> i % every.coerceAtLeast(1) == 0 }
            .map { clip.timelineAt(it) }

    /** Replaces beat markers in [fromUs, toUs) with frame-snapped ones at [timesUs]; user markers stay. */
    fun setMarkers(timeline: Timeline, fromUs: Long, toUs: Long, timesUs: List<Long>, newId: () -> String): Timeline {
        val kept = timeline.markers.filterNot { isBeat(it) && it.timeUs in fromUs until toUs }
        val taken = kept.map { it.timeUs }.toMutableSet()
        val added = timesUs.map { timeline.frameRate.snap(it) }.filter { taken.add(it) }.map { Marker(newId(), it, LABEL, COLOR) }
        return timeline.copy(markers = (kept + added).sortedBy { it.timeUs })
    }

    /**
     * Cut to beats: moves each cut between touching main-track clips to the nearest beat marker within [toleranceUs].
     * The left clip's tail and the right clip's head trade the same time, so the total length stays put. A cut is
     * left alone when a clip would run past its media ([availableUs]) or before its start. Returns the new timeline
     * and how many cuts moved.
     */
    fun snapCuts(
        timeline: Timeline,
        toleranceUs: Long,
        availableUs: (mediaId: String) -> Long = { Long.MAX_VALUE },
    ): Pair<Timeline, Int> {
        val track = timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO && !it.locked } ?: return timeline to 0
        val beats = timeline.markers.filter(::isBeat).map { it.timeUs }.sorted()
        if (beats.isEmpty()) return timeline to 0
        val clips = track.sortedClips.toMutableList()
        var moved = 0
        for (i in 0 until clips.size - 1) {
            val a = clips[i]
            val b = clips[i + 1]
            if (a.endUs != b.startUs || a.mediaId.isEmpty() || b.mediaId.isEmpty()) continue
            val cut = a.endUs
            val beat = beats.minBy { abs(it - cut) }.let { timeline.frameRate.snap(it) }
            if (beat == cut || abs(beat - cut) > toleranceUs) continue
            if (beat <= a.startUs || beat >= b.endUs) continue
            val aEnd = a.sourceFor(beat)
            val bStart = b.sourceFor(beat)
            if (aEnd <= a.sourceStartUs || aEnd > availableUs(a.mediaId)) continue
            if (bStart < 0 || bStart >= b.sourceEndUs) continue
            clips[i] = a.copy(sourceEndUs = aEnd)
            clips[i + 1] = b.copy(startUs = beat, sourceStartUs = bStart)
            moved++
        }
        if (moved == 0) return timeline to 0
        val byId = clips.associateBy { it.id }
        val newTrack = track.copy(clips = track.clips.map { byId[it.id] ?: it })
        return timeline.copy(tracks = timeline.tracks.map { if (it.id == track.id) newTrack else it }) to moved
    }

    fun clear(timeline: Timeline): Timeline = timeline.copy(markers = timeline.markers.filterNot(::isBeat))

    fun isBeat(m: Marker): Boolean = m.label == LABEL && m.color == COLOR
}
