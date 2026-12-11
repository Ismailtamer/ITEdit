package dev.itedit.core.timeline

/**
 * Edits on several selected clips at once (multi-select), each one undo step for the caller. Clips on locked
 * lanes and ids no longer on the timeline are left out, so a stale selection never fails the whole batch.
 */
object Batch {
    /** The ids from [ids] that are on the timeline, on unlocked lanes, latest start first. */
    fun editable(timeline: Timeline, ids: Set<String>): List<String> =
        timeline.tracks.filter { !it.locked }.flatMap { it.clips }.filter { it.id in ids }
            .sortedByDescending { it.startUs }.map { it.id }

    /** The ids from [ids] that still exist (any lane). */
    fun existing(timeline: Timeline, ids: Set<String>): Set<String> =
        timeline.tracks.flatMap { it.clips }.mapNotNullTo(LinkedHashSet()) { c -> c.id.takeIf { it in ids } }

    /** Deletes every editable clip in [ids]. Latest first, so ripple never moves a clip still to be deleted. */
    fun delete(timeline: Timeline, ids: Set<String>): Timeline =
        editable(timeline, ids).fold(timeline) { t, id -> Edits.delete(t, id) }

    /**
     * Puts a copy of every editable clip in [ids] right after the clip itself, like one-clip Duplicate. Latest
     * first, so with ripple each copy only pushes clips that come after it.
     */
    fun duplicate(timeline: Timeline, ids: Set<String>, newId: () -> String): Timeline =
        editable(timeline, ids).fold(timeline) { t, id -> Edits.duplicate(t, id, newId()) }
}
