package dev.itedit.core.project

import dev.itedit.core.project.SceneChanges.Kind
import kotlin.math.pow

/**
 * Auto sound design (Real SFX add-on): turns a scene scan into a short list of sound cues, one per sudden change,
 * to be placed on an audio lane from the bundled CC0 pack. Pure and offline; the app places the clips.
 */
object SoundDesign {
    /** Sound names in assets/sfx (CC0, uisfx "minimal" pack). */
    const val SWIPE = "swipe"
    const val SNAP = "snap"
    const val CLOSE = "close"
    const val PRESS = "press"
    const val OPEN = "open"
    val SOUNDS = listOf(SWIPE, SNAP, CLOSE, PRESS, OPEN)

    data class Cue(val timeUs: Long, val sound: String, val volume: Float)

    private const val MIN_GAP_US = 400_000L
    const val MAX_CUES = 40

    fun soundFor(kind: Kind): String = when (kind) {
        Kind.CUT -> SWIPE
        Kind.FLASH -> SNAP
        Kind.FADE -> CLOSE
        Kind.SPIKE -> PRESS
    }

    /** Level from the change's strength: -16 dB (weak) to -6 dB (strong), as a volume factor. */
    fun volumeFor(strength: Float): Float = 10.0.pow((-16.0 + 10.0 * strength.coerceIn(0f, 1f)) / 20.0).toFloat()

    /** Something to put a sound on, at timeline time. */
    data class Event(val timeUs: Long, val sound: String, val strength: Float)

    /** Where titles and stickers appear ([OPEN]) and where transitions happen ([SWIPE], fairly strong). */
    fun extraEvents(titleStartsUs: List<Long>, transitionTimesUs: List<Long>): List<Event> =
        titleStartsUs.map { Event(it, OPEN, 0.5f) } + transitionTimesUs.map { Event(it, SWIPE, 0.7f) }

    /**
     * One cue per change (at [toTimeline] of its time) and per [extra] event. Events closer than 0.4 s to the last
     * kept cue are dropped (the stronger one wins); at most [MAX_CUES] of the strongest are kept.
     */
    fun plan(changes: List<SceneChanges.Change>, toTimeline: (Long) -> Long, extra: List<Event> = emptyList()): List<Cue> {
        val all = changes.map { Event(toTimeline(it.timeUs).coerceAtLeast(0), soundFor(it.kind), it.strength) } + extra
        val kept = ArrayList<Event>()
        for (e in all.sortedBy { it.timeUs }) {
            val last = kept.lastOrNull()
            if (last != null && e.timeUs - last.timeUs < MIN_GAP_US) {
                if (e.strength > last.strength) kept[kept.lastIndex] = e
            } else kept += e
        }
        return kept.sortedByDescending { it.strength }.take(MAX_CUES).sortedBy { it.timeUs }
            .map { Cue(it.timeUs, it.sound, volumeFor(it.strength)) }
    }
}
