package dev.itedit.core.subtitle

/**
 * Guards every subtitle change that comes from outside the editor (AI router, Claude clipboard bridge,
 * imported files). The AI must never be allowed to silently shift, drop or merge cues.
 */
object SubtitleValidator {

    sealed interface Problem {
        val cueIndex: Int
        data class NonPositiveDuration(override val cueIndex: Int) : Problem
        data class NegativeStart(override val cueIndex: Int) : Problem
        data class OutOfOrder(override val cueIndex: Int) : Problem
        data class CountMismatch(override val cueIndex: Int, val expected: Int, val actual: Int) : Problem
        data class TimingChanged(override val cueIndex: Int) : Problem
        data class EmptyText(override val cueIndex: Int) : Problem
    }

    /** Structural checks on a single cue list. */
    fun validate(cues: List<SubtitleCue>): List<Problem> = buildList {
        cues.forEachIndexed { i, c ->
            if (c.startUs < 0) add(Problem.NegativeStart(i))
            if (c.endUs <= c.startUs) add(Problem.NonPositiveDuration(i))
            if (c.text.isBlank()) add(Problem.EmptyText(i))
            if (i > 0 && c.startUs < cues[i - 1].startUs) add(Problem.OutOfOrder(i))
        }
    }

    /**
     * Text-only edit check: [edited] must have the same number of cues with identical timings as [original].
     * Used before applying translated/optimized captions from the AI router or the clipboard bridge.
     */
    fun validateTextOnlyEdit(original: List<SubtitleCue>, edited: List<SubtitleCue>): List<Problem> = buildList {
        if (original.size != edited.size) {
            add(Problem.CountMismatch(minOf(original.size, edited.size), original.size, edited.size))
            return@buildList
        }
        original.zip(edited).forEachIndexed { i, (o, e) ->
            if (o.startUs != e.startUs || o.endUs != e.endUs) add(Problem.TimingChanged(i))
        }
        addAll(validate(edited))
    }
}
