package dev.itedit.core.ai

import dev.itedit.core.project.Shorts
import dev.itedit.core.project.TranscriptCuts

/**
 * AI help for one-tap Shorts: from the numbered sentences of a transcript it proposes the best self-contained
 * moments (a hook, a point, an ending) and a title for each. It only proposes sentence ranges; [Shorts.fromRanges]
 * checks them, and the user reviews every moment before anything is made.
 */
object ShortsAi {

    const val MAX_CHARS = 14_000
    private val LINE = Regex("""^\s*(\d+)\s*(?:[-–]\s*(\d+))?\s*[|:]\s*(.*)$""")

    /** Sentence indices split into pieces that each fit the size cap, so long videos are read in full. */
    fun chunks(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var from = 0
        var size = 0
        for (i in sentences.indices) {
            val n = line(words, sentences, i).length + 1
            if (size + n > MAX_CHARS && i > from) {
                out += from until i
                from = i
                size = 0
            }
            size += n
        }
        if (from < sentences.size) out += from until sentences.size
        return out
    }

    private fun line(words: List<TranscriptCuts.Word>, sentences: List<TranscriptCuts.Sentence>, i: Int): String {
        val s = sentences[i]
        val sec = words[s.from].startUs / 1_000_000
        return "${i + 1}| [${sec / 60}:${"%02d".format(sec % 60)}] " + words.subList(s.from, s.to).joinToString(" ") { it.text }
    }

    fun request(
        words: List<TranscriptCuts.Word>,
        sentences: List<TranscriptCuts.Sentence>,
        chunk: IntRange,
        count: Int,
        targetSeconds: Int,
    ): AiRequest {
        val system = "You pick the best moments of a long video to publish as vertical Shorts. Below are the numbered " +
            "sentences of its transcript with start times. Choose up to $count moments of about $targetSeconds seconds " +
            "each. A moment is consecutive whole sentences that stand alone: it opens with a hook (a question, a bold " +
            "claim, a story start), makes one point and ends on a finished thought. No overlaps. Best first. Give each " +
            "a short title (under 8 words) in the transcript's language. Reply with one line per moment as " +
            "\"first-last| title\" using the sentence numbers (e.g. \"12-19| Why sleep matters\") and nothing else."
        val body = chunk.joinToString("\n") { line(words, sentences, it) }
        return AiRequest(system, "Transcript:\n$body")
    }

    /** Ranges from a reply as (first, last inclusive, title), 0-based; lines outside [sentences] are dropped. */
    fun parse(reply: String, sentences: Int): List<Triple<Int, Int, String>> = reply.lineSequence().mapNotNull { raw ->
        val m = LINE.find(raw.replace("*", "")) ?: return@mapNotNull null
        val a = m.groupValues[1].toInt() - 1
        val b = (m.groupValues[2].toIntOrNull() ?: (a + 1)) - 1
        if (a !in 0 until sentences || b !in a until sentences) null
        else Triple(a, b, m.groupValues[3].trim().trim('"', '“', '”', '\'').trim())
    }.toList()
}
