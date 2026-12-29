package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.TrackKind

/**
 * Edit by text: the main track's spoken words as one script, in timeline order. Picking words gives ripple cuts
 * ([Fillers.Cut], applied with [Fillers.apply]) so one undo step removes them and captions stay in sync. Pure, so
 * Shorts and typed commands can reuse it.
 */
object TranscriptCuts {

    /** One word placed on the timeline. [clipId] keeps cuts from reaching over a clip boundary. */
    data class Word(val text: String, val startUs: Long, val endUs: Long, val clipId: String, val index: Int)

    /** Words [from] until [to] (exclusive) of the transcript, e.g. one sentence. */
    data class Sentence(val from: Int, val to: Int)

    private val SENTENCE_END = setOf('.', '!', '?', '؟', '…', '。', '۔')

    /** Gap that starts a new sentence even without punctuation. */
    private const val PAUSE_US = 900_000L

    /** Words of every main-track clip, in timeline order. Words cut out earlier are already outside the clips. */
    fun words(doc: ProjectDocument): List<Word> {
        val main = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.VIDEO } ?: return emptyList()
        val out = mutableListOf<Word>()
        for (c in main.sortedClips) {
            val base = c.speed.timeOf(c.sourceStartUs)
            fun at(src: Long) = c.startUs + c.speed.timeOf(src) - base
            doc.words[c.mediaId].orEmpty()
                .filter { it.startUs >= c.sourceStartUs && it.endUs <= c.sourceEndUs && it.text.isNotBlank() }
                .forEach { out += Word(it.text.trim(), at(it.startUs), at(it.endUs), c.id, out.size) }
        }
        return out
    }

    fun sentences(words: List<Word>): List<Sentence> {
        val out = mutableListOf<Sentence>()
        var from = 0
        for (i in words.indices) {
            val next = words.getOrNull(i + 1)
            val ends = words[i].text.trimEnd('"', '\'', ')', '»').lastOrNull() in SENTENCE_END ||
                next == null || next.clipId != words[i].clipId || next.startUs - words[i].endUs >= PAUSE_US
            if (ends) {
                out += Sentence(from, i + 1)
                from = i + 1
            }
        }
        return out
    }

    fun sentenceOf(words: List<Word>, index: Int): Sentence? = sentences(words).firstOrNull { index >= it.from && index < it.to }

    /**
     * Cuts that remove the [picked] word indices. A run of neighbouring picked words is one cut, widened to the
     * middle of the pause on each side (never past its clip), so no sliver of the old silence is left behind.
     */
    fun cuts(words: List<Word>, picked: Set<Int>): List<Fillers.Cut> {
        val out = mutableListOf<Fillers.Cut>()
        var i = 0
        while (i < words.size) {
            if (i !in picked) {
                i++
                continue
            }
            var j = i
            while (j + 1 < words.size && (j + 1) in picked && words[j + 1].clipId == words[i].clipId) j++
            val prev = words.getOrNull(i - 1)?.takeIf { it.clipId == words[i].clipId }
            val next = words.getOrNull(j + 1)?.takeIf { it.clipId == words[j].clipId }
            val a = if (prev != null) (prev.endUs + words[i].startUs) / 2 else words[i].startUs
            val b = if (next != null) (words[j].endUs + next.startUs) / 2 else words[j].endUs
            if (b > a) out += Fillers.Cut(a, b, words.subList(i, j + 1).joinToString(" ") { it.text })
            i = j + 1
        }
        return out
    }
}
