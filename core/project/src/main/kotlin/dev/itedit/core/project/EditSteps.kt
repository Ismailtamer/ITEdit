package dev.itedit.core.project

import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Transition
import dev.itedit.core.timeline.TransitionKind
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

    /** The same transition on every cut of the main track. */
    data class Transitions(val kind: TransitionKind) : Step

    /** Moves main-track cuts onto nearby beat marks (marks must exist already). */
    data object SnapToBeats : Step

    /** Cuts whole spoken sentences, by their 1-based number in [sentences]. Always runs before other steps so numbers still match. */
    data class CutSentences(val numbers: List<Int>) : Step

    /** [unsupported]: parts of the request no step covers, said back to the user. */
    data class Plan(val steps: List<Step>, val unsupported: List<String>)

    /** The main track's spoken sentences as plain text, in order: what the AI numbers and what [CutSentences] points at. */
    fun sentences(doc: ProjectDocument): List<String> {
        val words = TranscriptCuts.words(doc)
        return TranscriptCuts.sentences(words).map { s -> words.subList(s.from, s.to).joinToString(" ") { it.text.trim() } }
    }

    private fun mainClips(doc: ProjectDocument) = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.sortedClips.orEmpty()

    fun label(step: Step): String = when (step) {
        is Transitions -> "Add \"${step.kind.label}\" transitions between clips"
        SnapToBeats -> "Move cuts onto the beat"
        is CutSentences -> "Cut ${step.numbers.size} sentence${if (step.numbers.size == 1) "" else "s"}",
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
        is Transitions -> if (mainClips(doc).size < 2) "Needs at least two clips on the main track" else null
        SnapToBeats -> if (doc.timeline.markers.none(Beats::isBeat)) "Mark beats on a music clip first" else null
        is CutSentences -> if (step.numbers.none { it in 1..sentences(doc).size }) "No matching sentences (needs auto captions)" else null
        RemoveSilences -> if (doc.timeline.tracks.none { it.kind == TrackKind.VIDEO && it.clips.isNotEmpty() }) "No clips on the main track" else null
        is RemoveFillers -> if (doc.words.isEmpty()) "Needs auto captions first" else null
        is CaptionLook -> if (Captions.primaryTrack(doc)?.clips.isNullOrEmpty()) "Needs captions first" else null
    }

    /** Runs the steps in order; each sees the result of the one before. Steps with a [blocker] are skipped. */
    fun apply(doc: ProjectDocument, steps: List<Step>, newId: () -> String, silences: (Timeline) -> List<Silences.Cut>): ProjectDocument =
        steps.sortedBy { it !is CutSentences }.fold(doc) { d, step ->
            if (blocker(d, step) != null) return@fold d
            when (step) {
                is Transitions -> {
                    val first = mainClips(d).first()
                    d.copy(timeline = Edits.setTransitionAllCuts(d.timeline, first.id, Transition(step.kind)))
                }
                SnapToBeats -> {
                    val media = d.media.associateBy { it.id }
                    val available = { id: String -> media[id]?.takeIf { it.kind != MediaKind.IMAGE && it.durationUs > 0 }?.durationUs ?: Long.MAX_VALUE }
                    d.copy(timeline = Beats.snapCuts(d.timeline, 500_000, available).first)
                }
                is CutSentences -> {
                    val words = TranscriptCuts.words(d)
                    val all = TranscriptCuts.sentences(words)
                    val picked = step.numbers.mapNotNull { all.getOrNull(it - 1) }.flatMap { it.from until it.to }.toSet()
                    d.copy(timeline = Fillers.apply(d.timeline, TranscriptCuts.cuts(words, picked), newId))
                }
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
