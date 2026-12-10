package dev.itedit.core.project

import kotlin.math.log10

/** Pure helpers for voiceover recording (N-01). */
object Voiceover {
    /** Seconds counted down before recording starts. */
    const val COUNTDOWN_S = 3

    /** Level meter floor: anything quieter shows as an empty bar. */
    const val FLOOR_DB = -60f

    /** dBFS of a 16-bit peak such as `MediaRecorder.getMaxAmplitude()`; [FLOOR_DB] for silence. */
    fun peakDb(maxAmplitude: Int): Float {
        if (maxAmplitude <= 0) return FLOOR_DB
        val db = 20f * log10(maxAmplitude.coerceAtMost(32767) / 32767f)
        return db.coerceIn(FLOOR_DB, 0f)
    }

    /** Meter fill 0..1 for [peakDb], linear in dB. */
    fun meterFill(maxAmplitude: Int): Float = (peakDb(maxAmplitude) - FLOOR_DB) / -FLOOR_DB
}
