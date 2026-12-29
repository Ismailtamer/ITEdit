package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.math.log10
import kotlin.math.pow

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

    /**
     * Times (timeline µs) where sound starts after a quiet stretch of at least [minQuietUs] on any video lane, in order.
     * The loudness limit follows each clip's own noise floor (3x its quietest tenth), never below [Settings.thresholdDb],
     * so steady background music or hiss does not hide the pauses. The first sound of the timeline counts as a start.
     */
    fun soundStarts(
        timeline: Timeline,
        waveformOf: (Clip) -> Waveform?,
        minQuietUs: Long = 250_000,
        settings: Settings = Settings(),
    ): List<Long> {
        return timeline.tracks.filter { it.kind == TrackKind.VIDEO }
            .flatMap { trackSoundStarts(it, waveformOf, minQuietUs, settings) }.distinct().sorted()
    }

    private fun trackSoundStarts(main: dev.itedit.core.timeline.Track, waveformOf: (Clip) -> Waveform?, minQuietUs: Long, settings: Settings): List<Long> {
        val floorPeak = 10f.pow(settings.thresholdDb / 20f)
        val out = mutableListOf<Long>()
        var quietFor = Long.MAX_VALUE / 2
        var cursor = 0L
        for (clip in main.sortedClips) {
            if (clip.startUs > cursor) quietFor = addSat(quietFor, clip.startUs - cursor)
            val wf = waveformOf(clip)
            if (wf == null) { // no audio data: treated as quiet
                quietFor = addSat(quietFor, clip.endUs - clip.startUs)
                cursor = clip.endUs
                continue
            }
            val peaks = ArrayList<Float>()
            var t = clip.startUs
            while (t < clip.endUs) {
                val src = clip.sourceAt(t)
                val srcEnd = maxOf(src + 1, clip.sourceAt(minOf(t + STEP_US, clip.endUs - 1)))
                peaks += wf.peak(src, srcEnd) * clip.props.volume.at(src)
                t += STEP_US
            }
            val sorted = peaks.sorted()
            val noise = if (sorted.isEmpty()) 0f else sorted[sorted.size / 10]
            val limit = maxOf(floorPeak, noise * 3f)
            t = clip.startUs
            for (p in peaks) {
                if (p > limit) {
                    if (quietFor >= minQuietUs) out += t
                    quietFor = 0
                } else quietFor = addSat(quietFor, STEP_US)
                t += STEP_US
            }
            cursor = clip.endUs
        }
        return out
    }

    private fun addSat(a: Long, b: Long) = if (a > Long.MAX_VALUE / 2) a else a + b

    /** Next sound start after [fromUs], or null when there is none. */
    fun nextSoundStart(starts: List<Long>, fromUs: Long): Long? = starts.firstOrNull { it > fromUs + 50_000 }

    /** Closest sound start before [fromUs], or null when there is none. */
    fun prevSoundStart(starts: List<Long>, fromUs: Long): Long? = starts.lastOrNull { it < fromUs - 50_000 }
}
