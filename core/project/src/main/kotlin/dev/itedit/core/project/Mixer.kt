package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Track
import kotlin.math.log10

/** Mixer math (P2-19): lane gain with mute and solo, and meter levels. Pure, shared by preview, export and UI. */
object Mixer {

    /** Linear gain for every clip on [track]: 0 when muted, or when another lane is soloed and this one is not. */
    fun laneGain(track: Track, all: List<Track>): Float {
        if (track.audioMuted) return 0f
        val soloing = all.any { it.solo && it.kind in Edits.MIXABLE && !it.muted }
        if (soloing && !track.solo) return 0f
        return AudioMath.dbToGain(track.gainDb)
    }

    /**
     * Level of [clip] at timeline time [timeUs] for a meter: the source waveform's peak over +-50 ms, times the
     * clip's volume there and the lane gain. 0 outside the clip.
     */
    fun clipPeak(clip: Clip, timeUs: Long, waveform: Waveform, laneGain: Float): Float {
        if (timeUs !in clip) return 0f
        val src = clip.sourceAt(timeUs)
        return waveform.peak(src - WINDOW_US, src + WINDOW_US) * clip.props.volume.at(src) * laneGain
    }

    private const val WINDOW_US = 50_000L

    /** Meter floor in dBFS. */
    const val METER_FLOOR_DB = -60f

    /** Peak (0..1+, linear) to dBFS for a meter, clamped to [METER_FLOOR_DB]..+6. */
    fun meterDb(peak: Float): Float =
        if (peak <= 0f) METER_FLOOR_DB else (20f * log10(peak)).coerceIn(METER_FLOOR_DB, 6f)

    /** 0..1 position on a meter bar for [db]. */
    fun meterFraction(db: Float): Float = ((db - METER_FLOOR_DB) / -METER_FLOOR_DB).coerceIn(0f, 1f)
}
