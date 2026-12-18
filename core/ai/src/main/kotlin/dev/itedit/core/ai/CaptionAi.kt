package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.subtitle.SubtitleValidator

/**
 * Caption text edits through the AI router or the clipboard bridge. Only text may change: timings come from the
 * original cues, and the result must pass [SubtitleValidator.validateTextOnlyEdit] and be shown as a diff first.
 */
object CaptionAi {

    enum class Task { CLEANUP, TRANSLATE }

    /** Line break inside a cue, kept on one numbered line in the prompt. */
    private const val BREAK = " <br> "
    private val LINE = Regex("""^\s*(\d+)\s*[|:.)\]-]\s?(.*)$""")

    /** Cues per request, so a reply fits in free-tier output limits. */
    const val CHUNK = 120

    /**
     * [language] is the target and [from] the main source language ("" = detect each line); both may be names from
     * [Languages] (dialects are spelled out for the engine) or typed by hand. [instructions] is the user's saved
     * preset as [Instructions.forTextAi] text, appended after the format rules.
     */
    fun request(task: Task, cues: List<SubtitleCue>, language: String = "", from: String = "", instructions: String = ""): AiRequest {
        val job = when (task) {
            Task.CLEANUP -> "Fix spelling, punctuation and capitalization in these video captions. " +
                "Keep the wording and language; do not add or remove ideas."
            Task.TRANSLATE -> Languages.promptName(language.ifBlank { "English" }).let { target ->
                val source = if (from.isBlank()) "" else "The captions are mainly in ${Languages.promptName(from)}. "
                "Translate these video captions into $target. ${source}The video may mix several languages, even " +
                    "inside one line: work out each line's language on its own and translate every part into $target. " +
                    "Lines already fully in $target stay exactly as they are. Keep names, numbers and the speaker's " +
                    "tone, and keep each line short enough to read on screen."
            }
        }
        val system = "$job Each line is \"number| text\". Reply with exactly the same numbers, one line each, " +
            "in the same format and order, and nothing else. Keep \"<br>\" where it appears." + instructions
        val prompt = cues.mapIndexed { i, c -> "${i + 1}| ${c.text.replace("\n", BREAK).trim()}" }.joinToString("\n")
        return AiRequest(system, prompt)
    }

    data class Change(val index: Int, val before: String, val after: String)

    /** [edited] keeps the original timings; [problems] empty means it may be applied after the user sees [changes]. */
    data class Parsed(
        val edited: List<SubtitleCue>,
        val changes: List<Change>,
        val problems: List<SubtitleValidator.Problem>,
    ) {
        val ok: Boolean get() = problems.isEmpty()
    }

    /** Reads a reply for [original]. Missing, extra or out-of-range numbers show up as problems. */
    fun parse(original: List<SubtitleCue>, reply: String): Parsed {
        val texts = HashMap<Int, String>()
        var extra = 0
        for (m in reply.lineSequence().mapNotNull { LINE.find(it) }) {
            val raw = m.groupValues[1].toIntOrNull()
            if (raw == null) {
                extra++
                continue
            }
            val n = raw - 1
            if (n in original.indices && n !in texts) texts[n] = m.groupValues[2].trim() else extra++
        }
        val edited = original.indices.mapNotNull { i ->
            texts[i]?.let { original[i].copy(text = it.split(BREAK.trim()).joinToString("\n") { s -> s.trim() }) }
        }
        if (edited.size != original.size || extra > 0) {
            return Parsed(emptyList(), emptyList(), listOf(SubtitleValidator.Problem.CountMismatch(edited.size, original.size, edited.size + extra)))
        }
        return compare(original, edited)
    }

    /** Checks a full text-only edit of [original] and lists the lines that differ. */
    fun compare(original: List<SubtitleCue>, edited: List<SubtitleCue>): Parsed {
        val problems = SubtitleValidator.validateTextOnlyEdit(original, edited)
        if (problems.isNotEmpty()) return Parsed(emptyList(), emptyList(), problems)
        val changes = original.indices
            .filter { original[it].text != edited[it].text }
            .map { Change(it, original[it].text, edited[it].text) }
        return Parsed(edited, changes, problems)
    }
}
