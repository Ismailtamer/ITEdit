package dev.itedit.core.ai

import dev.itedit.core.project.RoughCut

/**
 * AI help for script-to-rough-cut (P3-03): for lines said in other words than the script, the AI picks which
 * numbered transcript phrases say each line. It only proposes; the user reviews every pick before the cut is built.
 */
object RoughCutAi {

    const val MAX_TRANSCRIPT_CHARS = 12_000
    private val LINE = Regex("""^\s*(\d+)\s*[|:.)\]-]\s*(.*)$""")
    private val RANGE = Regex("""(\d+)(?:\s*[-–]\s*(\d+))?""")

    /** [names] maps media id to a short clip name shown to the AI. Phrases past the size cap are left out. */
    fun request(beats: List<String>, phrases: List<RoughCut.Phrase>, names: Map<String, String>): AiRequest {
        val system = "You help edit a video. Below are the script lines and numbered phrases transcribed from the " +
            "recorded clips. For each script line, pick the consecutive phrases (from one clip) that say it best, even " +
            "if worded differently. Prefer the most complete, fluent take. Reply with one line per script line as " +
            "\"line| first-last\" (e.g. \"3| 14-16\" or \"3| 14\"), or \"line| none\" if no phrase says it. Nothing else."
        val script = beats.mapIndexed { i, b -> "${i + 1}| $b" }.joinToString("\n")
        val sb = StringBuilder()
        var media: String? = null
        for ((i, p) in phrases.withIndex()) {
            val head = if (p.mediaId != media) "Clip \"${names[p.mediaId] ?: p.mediaId}\":\n" else ""
            val line = "$head${i + 1}| ${p.text}\n"
            if (sb.length + line.length > MAX_TRANSCRIPT_CHARS) break
            sb.append(line)
            media = p.mediaId
        }
        return AiRequest(system, "Script:\n$script\n\nPhrases:\n$sb")
    }

    /** Picks from a reply: script line index (0-based) to phrase index range (0-based, inclusive). */
    fun parse(reply: String, beats: Int, phrases: Int): Map<Int, IntRange> = reply.lineSequence().mapNotNull { raw ->
        val m = LINE.find(raw.replace("*", "")) ?: return@mapNotNull null
        val line = m.groupValues[1].toInt() - 1
        val r = RANGE.find(m.groupValues[2]) ?: return@mapNotNull null
        val a = r.groupValues[1].toInt() - 1
        val b = (r.groupValues[2].toIntOrNull() ?: (a + 1)) - 1
        if (line !in 0 until beats || a !in 0 until phrases || b !in a until phrases) null else line to a..b
    }.toMap()

    /** Adds the AI's picks to [plan] as extra takes (first when the phone found nothing for that line). */
    fun merge(plan: List<RoughCut.Beat>, picks: Map<Int, RoughCut.Take>): List<RoughCut.Beat> = plan.map { beat ->
        val ai = picks[beat.index] ?: return@map beat
        val dup = beat.takes.any { it.mediaId == ai.mediaId && it.sourceStartUs < ai.sourceEndUs && ai.sourceStartUs < it.sourceEndUs }
        when {
            dup -> beat
            beat.takes.isEmpty() -> beat.copy(takes = listOf(ai))
            else -> beat.copy(takes = beat.takes + ai)
        }
    }
}
