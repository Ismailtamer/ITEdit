package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind

/**
 * Auto highlights for long footage: ranks short windows of the main track by how loud and lively their sound is
 * (steady level plus sudden rises such as speech, laughter, cheers, impacts), keeps the best ones up to a target
 * length and proposes everything else as cuts. Offline, from the cached waveforms; the result reuses the silence
 * cut flow, so the user reviews it and it applies as one undo step.
 */
object Highlights {
    private const val SEG_US = 2_000_000L
    private const val STEP_US = 100_000L

    /** Cuts that leave roughly [targetUs] of the best-sounding material; empty when the footage is already shorter. */
    fun removals(timeline: Timeline, waveformOf: (Clip) -> Waveform?, targetUs: Long): List<Silences.Cut> {
        val main = timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: return emptyList()
        val windows = mutableListOf<Silences.Cut>()
        val scores = mutableListOf<Double>()
        for (clip in main.sortedClips) {
            val wf = waveformOf(clip) ?: continue
            var t = clip.startUs
            while (t < clip.endUs) {
                val end = minOf(t + SEG_US, clip.endUs)
                if (end - t >= SEG_US / 2) {
                    windows += Silences.Cut(t, end)
                    scores += score(clip, wf, t, end)
                }
                t += SEG_US
            }
        }
        val total = windows.sumOf { it.durationUs }
        if (total <= targetUs) return emptyList()
        val keep = BooleanArray(windows.size)
        var kept = 0L
        for (i in scores.indices.sortedByDescending { scores[it] }) {
            if (kept >= targetUs || scores[i] <= 0.0) break
            keep[i] = true
            kept += windows[i].durationUs
        }
        // Merge consecutive dropped windows (and the gaps between clips' windows) into one cut each.
        val out = mutableListOf<Silences.Cut>()
        var i = 0
        while (i < windows.size) {
            if (keep[i]) { i++; continue }
            var j = i
            while (j + 1 < windows.size && !keep[j + 1] && windows[j + 1].startUs == windows[j].endUs) j++
            out += Silences.Cut(windows[i].startUs, windows[j].endUs)
            i = j + 1
        }
        return out
    }

    /** Mean level plus twice the mean sudden rise over the window, on 0..1 peaks. */
    internal fun score(clip: Clip, wf: Waveform, from: Long, to: Long): Double {
        var sum = 0.0
        var rise = 0.0
        var prev = 0.0
        var n = 0
        var t = from
        while (t < to) {
            val src = clip.sourceAt(t)
            val srcEnd = maxOf(src + 1, clip.sourceAt(minOf(t + STEP_US, to - 1)))
            val p = wf.peak(src, srcEnd).toDouble()
            sum += p
            if (n > 0 && p > prev) rise += p - prev
            prev = p
            n++
            t += STEP_US
        }
        return if (n == 0) 0.0 else sum / n + 2 * rise / n
    }
}
