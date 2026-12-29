package dev.itedit.core.project.quran

import dev.itedit.core.project.CaptionWords
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.ScriptAlign
import dev.itedit.core.project.SpokenWord
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.OpenFont
import dev.itedit.core.project.Transcripts
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.TrackKind

/**
 * Quran verse captions (Q-01): the words come only from the Tanzil text ([Quran]); what was heard in the audio is
 * used for time anchors and, in [QuranMatcher], to suggest which verse it is. Captions made here are locked
 * ([ProjectDocument.quranCaptions]): text edit, find and replace, spelling and translation tools skip them.
 */
object QuranCaptions {

    /** What [build] made. [bySpeech] is false when nothing was heard in the window and the times are an even spread. */
    data class Built(val cues: List<SubtitleCue>, val words: List<SpokenWord>, val bySpeech: Boolean)

    /** The text a recognised window holds, for [QuranMatcher.find]: the stored spoken words from [startUs] to [endUs]. */
    fun heardText(doc: ProjectDocument, startUs: Long, endUs: Long): String =
        CaptionWords.spokenIn(doc, startUs, endUs).joinToString(" ") { it.text.trim() }

    /**
     * Cues for [range] timed to the audio between [startUs] and [endUs] (timeline time), cut into lines of at most
     * [maxWords] words. Each cue's text is a run of the verse's own words; [Built.words] are those words with
     * their times, in timeline time.
     */
    fun build(doc: ProjectDocument, range: VerseRange, startUs: Long, endUs: Long, maxWords: Int = 6, quran: Quran = Quran.instance): Built {
        if (!quran.isValid(range)) throw EditException("There is no verse ${range}")
        if (endUs <= startUs) throw EditException("Nothing to caption here")
        val script = quran.script(range, maxWords)
        val spoken = CaptionWords.spokenIn(doc, startUs, endUs).filter { it.text.isNotBlank() }
        val bySpeech = spoken.isNotEmpty()
        val heard = if (bySpeech) listOf(segment(spoken, startUs)) else listOf(spread(script, endUs - startUs))
        val lines = ScriptAlign.align(script, heard)
        val cues = lines.mapIndexed { i, seg ->
            val s = startUs + seg.startMs * 1_000
            val nextStart = lines.getOrNull(i + 1)?.let { startUs + it.startMs * 1_000 } ?: endUs
            // A line stays up at least 0.4 s when the gap after it allows.
            val e = maxOf(startUs + seg.endMs * 1_000, minOf(s + MIN_US, nextStart))
            SubtitleCue(s, e.coerceAtMost(maxOf(nextStart, s + 1)), seg.text)
        }
        val words = lines.flatMap { it.words }.map { SpokenWord(startUs + it.startMs * 1_000, startUs + maxOf(it.startMs, it.endMs) * 1_000, it.text.trim()) }
        return Built(cues, words, bySpeech)
    }

    /** Heard words as one segment in ms from [origin] (the form [ScriptAlign.align] takes). */
    private fun segment(spoken: List<SpokenWord>, origin: Long): Transcripts.Segment {
        val ws = spoken.map { Transcripts.Word((it.startUs - origin) / 1_000, (it.endUs - origin) / 1_000, " " + it.text.trim()) }
        return Transcripts.Segment(ws.first().startMs, ws.last().endMs, ws.joinToString("") { it.text }.trim(), ws)
    }

    /** No speech to anchor to: the script's own words stand in as "heard" so they come out evenly spread over [spanUs]. */
    private fun spread(script: String, spanUs: Long): Transcripts.Segment {
        val words = script.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val weights = words.map { maxOf(2, QuranMatcher.key(it).length) + 1 }
        val total = weights.sum().toDouble()
        var at = 0.0
        val ms = spanUs / 1_000.0
        val ws = words.mapIndexed { i, w ->
            val from = at
            at += ms * weights[i] / total
            Transcripts.Word(from.toLong(), at.toLong(), " $w")
        }
        return Transcripts.Segment(0, ms.toLong(), words.joinToString(" "), ws)
    }

    /**
     * Adds [built] on a new subtitle track [newTrackId] above the main caption track (the heard captions stay below,
     * untouched), marks every cue as verse text of [range], and swaps the stored spoken words in the window for the
     * verse's own words so word-synced caption styles follow the recitation. Returns the document.
     */
    fun add(doc: ProjectDocument, built: Built, range: VerseRange, newTrackId: String, newId: () -> String): ProjectDocument {
        val source = Captions.primaryTrack(doc) ?: throw EditException("No subtitle track")
        if (built.cues.isEmpty()) throw EditException("No verse text to add")
        val withTrack = Captions.addTrackAbove(doc, source.id, newTrackId, built.cues, newId)
        val added = withTrack.timeline.tracks.first { it.id == newTrackId }.clips.filter(Captions::isCaption)
        if (added.isEmpty()) throw EditException("No room for the verse captions here")
        val marked = withTrack.copy(quranCaptions = withTrack.quranCaptions + added.associate { it.mediaId to range.toString() })
        return if (built.bySpeech) withVerseWords(marked, built) else marked
    }

    /** Replaces stored spoken words under the verse window with the aligned verse words (source time of the clip that holds them). */
    private fun withVerseWords(doc: ProjectDocument, built: Built): ProjectDocument {
        if (built.words.isEmpty()) return doc
        val from = built.words.first().startUs
        val to = built.words.last().endUs
        val track = doc.timeline.tracks.firstOrNull { t ->
            (t.kind == TrackKind.VIDEO || t.kind == TrackKind.AUDIO) && t.clips.any { it.startUs < to && it.endUs > from && doc.words[it.mediaId].orEmpty().isNotEmpty() }
        } ?: return doc
        var words = doc.words
        for (clip in track.sortedClips.filter { it.startUs < to && it.endUs > from && doc.words[it.mediaId].orEmpty().isNotEmpty() }) {
            val a = clip.sourceAt(maxOf(from, clip.startUs))
            val b = clip.sourceAt(minOf(to, clip.endUs))
            val fresh = built.words.filter { it.startUs >= clip.startUs && it.endUs <= clip.endUs }
                .map { SpokenWord(clip.sourceAt(it.startUs), clip.sourceAt(it.endUs), it.text) }
            val kept = words.getValue(clip.mediaId).filter { it.endUs <= a || it.startUs >= b }
            words = words + (clip.mediaId to (kept + fresh).sortedBy { it.startUs })
        }
        return doc.copy(words = words)
    }

    /** The reference ("2:255") of a verse caption, or null. */
    fun reference(doc: ProjectDocument, clip: Clip): String? = doc.quranCaptions[clip.mediaId]

    /** Free (OFL) Quran-script font that draws every mark of the Uthmani text; fetched on first use, then kept in the font library. */
    val FONT = OpenFont(
        "Amiri Quran", "https://raw.githubusercontent.com/google/fonts/main/ofl/amiriquran/AmiriQuran-Regular.ttf",
        FontScript.ARABIC, "OFL", "Amiri Quran project", "Quran text with all marks",
    )

    private const val MIN_US = 400_000L
}
