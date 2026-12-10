package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlinx.serialization.Serializable

/** One spoken word, timed in its media file's own (source) time, so timeline edits never shift it. */
@Serializable
data class SpokenWord(val startUs: Long, val endUs: Long, val text: String)

/**
 * Filler-word cuts (P3-03): "um", "uh" and friends, found from the word timings that auto captions keep in
 * [ProjectDocument.words]. Like [Silences], each one is a suggestion the user ticks or not; accepted ones become
 * ripple cuts in one undo step.
 */
object Fillers {

    data class Cut(val startUs: Long, val endUs: Long, val text: String) {
        val durationUs: Long get() = endUs - startUs
    }

    /** Hesitation sounds (normalized: lowercase letters only). Matched whole-word. */
    private val HESITATIONS = listOf(
        "u+h+m*", "u+m+", "e+r+m+", "e+r{2,}", "a+h+", "h+m+", "m{2,}", "e+h+m*", "e+m{2,}", "e+u+h+", "ä+h+m*", "ö+h+m*",
        "[اإأآ]?م{2,}", "[اإأآ]+ه+",
    ).map(::Regex)

    /** Verbal tics that are often, but not always, filler: offered only when asked for. */
    private val TICS = listOf(listOf("like"), listOf("you", "know"), listOf("i", "mean"), listOf("basically"), listOf("يعني"))

    private const val PAD_US = 30_000L

    /**
     * Speech models tidy "um" and "uh" away unless the prompt already has some, so auto captions send this when
     * the user wants filler cuts. English only: it would bias other languages.
     */
    const val KEEP_FILLERS_PROMPT = "Um, so, uh, I was like, hmm, thinking about it. Uh, yeah."

    internal fun normalize(word: String): String = word.lowercase().filter(Char::isLetter)

    fun isHesitation(word: String): Boolean {
        val n = normalize(word)
        return n.isNotEmpty() && HESITATIONS.any { it.matches(n) }
    }

    /**
     * Stores the words of [segments] (ms from [clip]'s source start, as auto captions return them) for the clip's
     * media, replacing any older words in the clip's source range.
     */
    fun record(doc: ProjectDocument, clip: Clip, segments: List<Transcripts.Segment>): ProjectDocument {
        val fresh = segments.flatMap { it.words }.mapNotNull { w ->
            val text = w.text.trim()
            if (text.isEmpty()) null
            else SpokenWord(clip.sourceStartUs + w.startMs * 1_000, clip.sourceStartUs + maxOf(w.startMs, w.endMs) * 1_000, text)
        }
        if (fresh.isEmpty()) return doc
        val kept = doc.words[clip.mediaId].orEmpty().filter { it.endUs <= clip.sourceStartUs || it.startUs >= clip.sourceEndUs }
        return doc.copy(words = doc.words + (clip.mediaId to (kept + fresh).sortedBy { it.startUs }))
    }

    /** Cut suggestions for every main-track clip with stored words, in timeline order. */
    fun find(doc: ProjectDocument, includeTics: Boolean = false): List<Cut> {
        val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: return emptyList()
        return merge(main.sortedClips.flatMap { c -> inClip(c, doc.words[c.mediaId].orEmpty(), includeTics) })
    }

    internal fun inClip(clip: Clip, words: List<SpokenWord>, includeTics: Boolean): List<Cut> {
        val inside = words.filter { it.startUs >= clip.sourceStartUs && it.endUs <= clip.sourceEndUs }
        val norm = inside.map { normalize(it.text) }
        val base = clip.speed.timeOf(clip.sourceStartUs)
        fun toTimeline(src: Long) = clip.startUs + clip.speed.timeOf(src) - base
        val out = mutableListOf<Cut>()
        var i = 0
        while (i < inside.size) {
            val len = when {
                norm[i].isNotEmpty() && HESITATIONS.any { it.matches(norm[i]) } -> 1
                includeTics -> TICS.firstOrNull { t -> t.indices.all { k -> norm.getOrNull(i + k) == t[k] } }?.size ?: 0
                else -> 0
            }
            if (len == 0) {
                i++
                continue
            }
            val first = inside[i]
            val last = inside[i + len - 1]
            // A little air either side, never into the neighbouring words.
            val from = maxOf(first.startUs - PAD_US, inside.getOrNull(i - 1)?.endUs ?: clip.sourceStartUs)
            val to = minOf(last.endUs + PAD_US, inside.getOrNull(i + len)?.startUs ?: clip.sourceEndUs)
            val a = toTimeline(from).coerceIn(clip.startUs, clip.endUs)
            val b = toTimeline(to).coerceIn(clip.startUs, clip.endUs)
            if (b > a) out += Cut(a, b, inside.subList(i, i + len).joinToString(" ") { it.text.trim().trim(',', '.', '…') })
            i += len
        }
        return out
    }

    /** Back-to-back fillers ("um, uh") become one cut. */
    private fun merge(cuts: List<Cut>): List<Cut> = cuts.sortedBy { it.startUs }.fold(mutableListOf()) { acc, c ->
        val prev = acc.lastOrNull()
        if (prev != null && c.startUs <= prev.endUs) acc[acc.lastIndex] = Cut(prev.startUs, maxOf(prev.endUs, c.endUs), "${prev.text} ${c.text}")
        else acc += c
        acc
    }

    /** Applies the chosen [cuts], last first so earlier ranges keep their times. */
    fun apply(timeline: Timeline, cuts: List<Cut>, newId: () -> String): Timeline =
        cuts.sortedByDescending { it.startUs }.fold(timeline) { t, c -> Edits.rippleCut(t, c.startUs, c.endUs, newId) }

    /** Caption text without hesitation sounds, e.g. "So, um, we start" to "So, we start". */
    fun stripHesitations(text: String): String {
        val out = text.split(' ').filterNot { isHesitation(it) }.joinToString(" ")
            .replace(Regex(",\\s*,"), ",").replace(Regex("^[,\\s]+"), "").trim()
        return if (text.firstOrNull()?.isUpperCase() == true) out.replaceFirstChar { it.uppercaseChar() } else out
    }
}
