package dev.itedit.core.timeline

import kotlinx.serialization.Serializable

/** Per-clip audio finishing (P2-07): fades, a 3-band EQ in dB, and auto-ducking under the main video's sound. */
@Serializable
data class AudioFx(
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
    val lowDb: Float = 0f,
    val midDb: Float = 0f,
    val highDb: Float = 0f,
    /** Lower this clip while main-track video clips play their sound (music under voice). */
    val duck: Boolean = false,
    /** Clean voice (P2-19): rumble cut below 80 Hz plus a soft noise gate for hiss and room tone between words. */
    val cleanVoice: Boolean = false,
    /** Stereo position (N-35): -1 left .. 0 centre .. 1 right, constant power. Mono sources stay mono. */
    val pan: Float = 0f,
    /** Voice compressor (N-35): evens out loud and quiet words, then a little make-up gain. */
    val compress: Boolean = false,
) {
    init {
        require(fadeInUs >= 0 && fadeOutUs >= 0) { "Negative fade" }
        require(listOf(lowDb, midDb, highDb).all { it in -MAX_DB..MAX_DB }) { "EQ gain out of range" }
        require(pan in -1f..1f) { "Pan out of range" }
    }

    val hasEq: Boolean get() = lowDb != 0f || midDb != 0f || highDb != 0f
    val isNeutral: Boolean get() = this == AudioFx()

    companion object {
        const val MAX_DB = 12f
        val FADES = listOf(0L, 500_000L, 1_000_000L, 2_000_000L, 3_000_000L)

        /** EQ presets: name to (low, mid, high) dB. */
        val EQ_PRESETS = listOf(
            "Flat" to Triple(0f, 0f, 0f),
            "Voice" to Triple(-3f, 4f, 2f),
            "Bass boost" to Triple(6f, 0f, -1f),
            "Bright" to Triple(-1f, 1f, 5f),
            "Warm" to Triple(3f, 1f, -3f),
            "Radio" to Triple(-12f, 6f, -8f),
        )
    }
}
