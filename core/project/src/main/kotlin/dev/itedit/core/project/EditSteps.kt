package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind

/**
 * The fixed list of edits a typed or spoken command can ask for. The AI only picks from these (see CommandAi in
 * core:ai); the user ticks the ones to run, and [apply] runs them as one document change (one undo step).
 * To add a tool later (Shorts, dubbing...), add a [Step], its [label], [blocker] and [apply] branch, and its entry
 * in CommandAi's catalog.
 */
object EditSteps {

    sealed interface Step
    data object RemoveSilences : Step
    data class RemoveFillers(val tics: Boolean = false) : Step

    /** Caption look changes; null fields stay as they are. Colors are ARGB, [position] and [size] as in SubtitleStyle. */
    data class CaptionLook(
        val color: Int? = null,
        val highlight: Int? = null,
        val position: Float? = null,
        val size: Float? = null,
        val bold: Boolean? = null,
        val uppercase: Boolean? = null,
    ) : Step

    /** [unsupported]: parts of the request no step covers, said back to the user. */
    data class Plan(val steps: List<Step>, val unsupported: List<String>)

    fun label(step: Step): String = when (step) {
        RemoveSilences -> "Remove silent pauses"
        is RemoveFillers -> if (step.tics) "Remove \"um\", \"uh\" and tics like \"you know\"" else "Remove \"um\" and \"uh\""
        is CaptionLook -> "Change caption look: " + listOfNotNull(
            step.color?.let { "text colour" }, step.highlight?.let { "spoken-word colour" },
            step.position?.let { "position" }, step.size?.let { "size" },
            step.bold?.let { if (it) "bold" else "not bold" }, step.uppercase?.let { if (it) "capitals" else "normal case" },
        ).joinToString(", ").ifEmpty { "no change" }
    }

    /** Why [step] can't run on [doc] right now, or null when it can. */
    fun blocker(doc: ProjectDocument, step: Step): String? = when (step) {
        RemoveSilences -> if (doc.timeline.tracks.none { it.kind == TrackKind.VIDEO && it.clips.isNotEmpty() }) "No clips on the main track" else null
        is RemoveFillers -> if (doc.words.isEmpty()) "Needs auto captions first" else null
        is CaptionLook -> if (Captions.primaryTrack(doc)?.clips.isNullOrEmpty()) "Needs captions first" else null
    }

    /** Runs the steps in order; each sees the result of the one before. Steps with a [blocker] are skipped. */
    fun apply(doc: ProjectDocument, steps: List<Step>, newId: () -> String, silences: (Timeline) -> List<Silences.Cut>): ProjectDocument =
        steps.fold(doc) { d, step ->
            if (blocker(d, step) != null) return@fold d
            when (step) {
                RemoveSilences -> d.copy(timeline = Silences.apply(d.timeline, silences(d.timeline), newId))
                is RemoveFillers -> d.copy(timeline = Fillers.apply(d.timeline, Fillers.find(d, step.tics), newId))
                is CaptionLook -> {
                    val track = Captions.primaryTrack(d) ?: return@fold d
                    val s = Captions.style(d, track.id)
                    Captions.setStyle(
                        d, track.id,
                        s.copy(
                            color = step.color ?: s.color,
                            highlightColor = step.highlight ?: s.highlightColor,
                            positionY = step.position ?: s.positionY,
                            sizeFraction = step.size ?: s.sizeFraction,
                            bold = step.bold ?: s.bold,
                            uppercase = step.uppercase ?: s.uppercase,
                            presetId = null,
                        ),
                    )
                }
            }
        }
}
