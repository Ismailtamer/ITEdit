package dev.itedit.core.timeline

/** Magnetic snapping for drags and trims (docs/UX.md "Snapping"). */
object Snapping {

    /** Edges of every clip (except [excludeClipId]), markers, the playhead and project start; none when snapping is off. */
    fun targets(timeline: Timeline, playheadUs: Long, excludeClipId: String? = null): List<Long> = if (!timeline.snapEnabled) emptyList() else buildList {
        add(0L)
        timeline.markers.forEach { add(it.timeUs) }
        add(playheadUs)
        timeline.tracks.forEach { t ->
            t.clips.forEach { c -> if (c.id != excludeClipId) { add(c.startUs); add(c.endUs) } }
        }
    }.distinct().sorted()

    /** Nearest target within [thresholdUs] of [candidateUs], or null when nothing is close enough. */
    fun snap(candidateUs: Long, targets: List<Long>, thresholdUs: Long): Long? =
        targets.minByOrNull { kotlin.math.abs(it - candidateUs) }
            ?.takeIf { kotlin.math.abs(it - candidateUs) <= thresholdUs }
}
