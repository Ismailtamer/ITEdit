package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.math.log10

/**
 * Silence cut suggestions (P3-03): quiet stretches on the main track, found offline from the waveforms. Each is a
 * proposal the user ticks or not; accepted ones become ripple cuts in one undo step.
 */
object Silences {

    data class Cut(val startUs: Long, val endUs: Long) {
        val durationUs: Long get() = endUs - startUs
    }

    data class Settings(
        val thresholdDb: Float = -40f,
        val minSilenceUs: Long = 700_000,
        /** Quiet kept on each side so speech doesn't sound clipped. */
        val padUs: Long = 120_000,
    )

    private const val STEP_US = 20_000L

    /** Quiet ranges inside [clip] (timeline time), already shrunk by the padding. */
    fun inClip(clip: Clip, waveform: Waveform, settings: Settings = Settings()): List<Cut> {
        val out = mutableListOf<Cut>()
        var runStart = -1L
        var t = clip.startUs
        while (t < clip.endUs) {
            val src = clip.sourceAt(t)
            // Read the whole source span this step covers, so sped-up clips skip no sound.
            val srcEnd = maxOf(src + 1, clip.sourceAt(minOf(t + STEP_US, clip.endUs - 1)))
            val peak = waveform.peak(src, srcEnd) * clip.props.volume.at(src)
            val quiet = peak <= 0f || 20f * log10(peak) < settings.thresholdDb
            if (quiet && runStart < 0) runStart = t
            if (!quiet && runStart >= 0) {
                add(out, runStart, t, settings)
                runStart = -1
            }
            t += STEP_US
        }
        if (runStart >= 0) add(out, runStart, clip.endUs, settings)
        return out
    }

    private fun add(out: MutableList<Cut>, start: Long, end: Long, s: Settings) {
        if (end - start < s.minSilenceUs) return
        val a = start + s.padUs
        val b = end - s.padUs
        if (b > a) out += Cut(a, b)
    }

    /** Suggestions for every main-track clip that has a waveform, in time order. */
    fun find(timeline: Timeline, waveformOf: (Clip) -> Waveform?, settings: Settings = Settings()): List<Cut> {
        val main = timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: return emptyList()
        return main.sortedClips.flatMap { c -> waveformOf(c)?.let { inClip(c, it, settings) }.orEmpty() }
    }

    /** Applies the chosen [cuts], last first so earlier ranges keep their times. */
    fun apply(timeline: Timeline, cuts: List<Cut>, newId: () -> String): Timeline =
        cuts.sortedByDescending { it.startUs }.fold(timeline) { t, c -> Edits.rippleCut(t, c.startUs, c.endUs, newId) }
}
