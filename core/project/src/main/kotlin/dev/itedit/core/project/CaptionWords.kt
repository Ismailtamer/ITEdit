package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.TrackKind

/**
 * One word of a caption's displayed text: chars [start, end) and when it is spoken, in timeline time.
 * [fixed] words (a "Speaker: " label) have no timing and always show plainly.
 */
data class WordTiming(val start: Int, val end: Int, val startUs: Long, val endUs: Long, val fixed: Boolean = false)

/**
 * Word timings for word-synced caption styles (karaoke, cloud and friends). Uses the spoken words that auto
 * captions keep in [ProjectDocument.words] when they line up with the caption text, and spreads the rest of the
 * caption's time over its words by length otherwise, so hand-typed and imported captions animate too.
 */
object CaptionWords {

    /** A caption ready to draw: displayed text and its word timings, in timeline time. */
    data class Cue(val startUs: Long, val endUs: Long, val text: String, val words: List<WordTiming>, val placement: CaptionPlacement? = null, val look: SpeakerLook? = null)

    /** Non-blank captions of [trackId] in time order, with word timings, for the preview and burn-in. */
    fun cues(doc: ProjectDocument, trackId: String): List<Cue> =
        doc.timeline.tracks.firstOrNull { it.id == trackId }?.sortedClips.orEmpty()
            .filter(Captions::isCaption)
            .mapNotNull { c ->
                val text = Captions.displayText(doc, trackId, c).takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Cue(c.startUs, c.endUs, text, timings(doc, trackId, c, text), doc.captionPlacements[c.id], Captions.lookOf(doc, c))
            }

    /** A sample caption for style thumbnails, words evenly spread over [durationUs]. */
    fun sample(text: String, durationUs: Long): Cue = Cue(0, durationUs, text, align(text, 0, 0, durationUs, emptyList()))

    /** Word char ranges of [text], split at whitespace only, so Arabic letter joins stay whole. */
    fun tokens(text: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            val s = i
            while (i < text.length && !text[i].isWhitespace()) i++
            if (i > s) out += s until i
        }
        return out
    }

    /** Timings for [display] (the caption's [Captions.displayText]) of caption [clip] on [trackId]. */
    fun timings(doc: ProjectDocument, trackId: String, clip: Clip, display: String = Captions.displayText(doc, trackId, clip)): List<WordTiming> {
        val labelLen = (display.length - Captions.text(doc, clip).length).coerceAtLeast(0)
        // Never zip source-language ASR word timestamps onto translated tracks (word order differs across languages).
        val spoken = if (trackId in doc.translatedTracks) emptyList() else spokenIn(doc, clip.startUs, clip.endUs)
        return align(display, labelLen, clip.startUs, clip.endUs, spoken)
    }

    /**
     * Spoken words between [startUs] and [endUs], in timeline time: from the first video or audio track whose clips
     * there have stored words.
     */
    fun spokenIn(doc: ProjectDocument, startUs: Long, endUs: Long): List<SpokenWord> {
        for (track in doc.timeline.tracks) {
            if (track.kind != TrackKind.VIDEO && track.kind != TrackKind.AUDIO) continue
            val found = track.sortedClips.filter { it.startUs < endUs && it.endUs > startUs }.flatMap { c ->
                doc.words[c.mediaId].orEmpty()
                    .filter { it.startUs >= c.sourceStartUs && it.endUs <= c.sourceEndUs }
                    .map { SpokenWord(c.timelineAt(it.startUs), c.timelineAt(it.endUs), it.text) }
            }.filter { it.endUs > startUs && it.startUs < endUs }
            if (found.isNotEmpty()) return found.sortedBy { it.startUs }
        }
        return emptyList()
    }

    /** Letters and digits only, lower case, Arabic alef/ta/ya forms folded, diacritics dropped. */
    internal fun normalize(s: String): String = buildString {
        for (c in s.lowercase()) when {
            c in "أإآٱ" -> append('ا')
            c == 'ة' -> append('ه')
            c == 'ى' -> append('ي')
            c.isLetterOrDigit() -> append(c)
        }
    }

    /**
     * Matches the words of [text] (after the first [labelLen] chars, which are a fixed label) to [spoken] in order,
     * then fills unmatched words between their matched neighbours by length. Result is in order and inside the cue.
     */
    fun align(text: String, labelLen: Int, cueStartUs: Long, cueEndUs: Long, spoken: List<SpokenWord>): List<WordTiming> {
        val all = tokens(text)
        val fixed = all.filter { it.first < labelLen }.map { WordTiming(it.first, it.last + 1, cueStartUs, cueStartUs, fixed = true) }
        val words = all.filter { it.first >= labelLen }
        if (words.isEmpty()) return fixed
        val starts = LongArray(words.size) { -1 }
        val ends = LongArray(words.size) { -1 }
        val inCue = spoken.filter { it.endUs > cueStartUs && it.startUs < cueEndUs }
        if (inCue.size == words.size) {
            inCue.forEachIndexed { i, w -> starts[i] = w.startUs; ends[i] = w.endUs }
        } else {
            var cursor = 0
            words.forEachIndexed { i, r ->
                val key = normalize(text.substring(r.first, r.last + 1))
                if (key.isEmpty()) return@forEachIndexed
                val j = (cursor until minOf(inCue.size, cursor + 4)).firstOrNull { normalize(inCue[it].text) == key } ?: return@forEachIndexed
                starts[i] = inCue[j].startUs
                ends[i] = inCue[j].endUs
                cursor = j + 1
            }
        }
        // Fill each run of unmatched words between the previous match's end and the next match's start.
        var i = 0
        while (i < words.size) {
            if (starts[i] >= 0) { i++; continue }
            var j = i
            while (j < words.size && starts[j] < 0) j++
            val from = if (i > 0) ends[i - 1] else cueStartUs
            val to = if (j < words.size) starts[j] else cueEndUs
            val weights = (i until j).map { k -> normalize(text.substring(words[k].first, words[k].last + 1)).length + 1L }
            val span = (to - from).coerceAtLeast(0)
            var acc = 0L
            val total = weights.sum()
            for (k in i until j) {
                starts[k] = from + span * acc / total
                acc += weights[k - i]
                ends[k] = from + span * acc / total
            }
            i = j
        }
        var last = cueStartUs
        val timed = words.mapIndexed { k, r ->
            val s = starts[k].coerceIn(last, cueEndUs)
            val e = ends[k].coerceIn(s, cueEndUs)
            last = s
            WordTiming(r.first, r.last + 1, s, e)
        }
        return fixed + timed
    }
}
