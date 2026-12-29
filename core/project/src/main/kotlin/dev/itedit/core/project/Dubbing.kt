package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Prop
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind

/**
 * Auto dubbing: the lines of one caption track (usually a translated one) are spoken by a voice and each take is placed on
 * its own audio lane at its line's start. A take longer than its line may run on into the gap before the next line, then
 * speeds up (pitch kept) up to [MAX_SPEED]; beyond that it is cut short and the line is reported as too long, so the user
 * can shorten the translation instead of hearing rushed speech. Verse captions never reach here: [Captions.rawCues] skips them.
 */
object Dubbing {
    const val MAX_SPEED = 1.25f
    /** Silence kept between a take and the next line. */
    const val GAP_US = 80_000L
    /** How far the last line may run on past its cue. */
    const val TAIL_US = 2_000_000L
    private const val MIN_US = 100_000L

    /** One take's timing: where it starts, how fast it plays and whether it still had to be cut. */
    data class Fit(val startUs: Long, val speed: Float, val lengthUs: Long, val cut: Boolean)

    /** The lines to speak: the track's own cues with text, in time order. */
    fun lines(doc: ProjectDocument, trackId: String): List<SubtitleCue> =
        Captions.rawCues(doc, trackId).filter { it.text.isNotBlank() }.sortedBy { it.startUs }

    /** Fits a take of [speechUs] to [cue], given where the next line starts. */
    fun fit(cue: SubtitleCue, nextStartUs: Long?, speechUs: Long): Fit {
        val cueLen = (cue.endUs - cue.startUs).coerceAtLeast(1)
        // Never past the next line, even when cues touch or overlap, so takes on one lane can't collide.
        val room = (nextStartUs?.let { it - GAP_US - cue.startUs } ?: (cueLen + TAIL_US)).coerceAtLeast(MIN_US)
        if (speechUs <= room) return Fit(cue.startUs, 1f, speechUs, false)
        val needed = speechUs.toDouble() / room
        if (needed <= MAX_SPEED) return Fit(cue.startUs, needed.toFloat().coerceAtLeast(1f), room, false)
        return Fit(cue.startUs, MAX_SPEED, room, true)
    }

    /** Fits every line; [speechUs] holds each line's take length, in the same order as [lines]. */
    fun fitAll(lines: List<SubtitleCue>, speechUs: List<Long>): List<Fit> =
        lines.mapIndexed { i, cue -> fit(cue, lines.getOrNull(i + 1)?.startUs, speechUs[i]) }

    /** A rendered take and its timing. */
    data class Take(val ref: MediaRef, val fit: Fit)

    /** Puts [takes] on one new audio lane [trackId]; the files are added to the project's media. */
    fun place(doc: ProjectDocument, takes: List<Take>, trackId: String, newId: () -> String): ProjectDocument {
        val frames = doc.timeline.frameRate
        val starts = takes.map { frames.snap(it.fit.startUs) }
        val clips = takes.mapIndexed { i, (ref, fit) ->
            // Frame snapping must not push a take into the next one.
            val room = starts.getOrNull(i + 1)?.let { it - starts[i] } ?: Long.MAX_VALUE
            val length = minOf(fit.lengthUs, room).coerceAtLeast(1)
            val srcLen = (length * fit.speed).toLong().coerceIn(1, ref.durationUs.coerceAtLeast(1))
            Clip(newId(), ref.id, starts[i], 0, srcLen, speed = Speed(factor = fit.speed))
        }
        if (clips.isEmpty()) return doc
        val known = doc.media.map { it.id }.toSet()
        return doc.copy(
            timeline = doc.timeline.copy(tracks = doc.timeline.tracks + Track(trackId, TrackKind.AUDIO, clips)),
            media = doc.media + takes.map { it.ref }.filter { it.id !in known }.distinctBy { it.id },
        )
    }

    /** Sets the original sound (the main video clips) to [volume], 0 mutes it. Audio lanes such as music stay as they are. */
    fun duckOriginal(doc: ProjectDocument, volume: Float): ProjectDocument {
        var tl = doc.timeline
        for (t in doc.timeline.tracks) {
            if (t.kind != TrackKind.VIDEO || t.locked) continue
            for (c in t.clips) tl = Edits.setProps(tl, c.id, c.startUs, mapOf(Prop.VOLUME to volume))
        }
        return doc.copy(timeline = tl)
    }

    /**
     * Adds the dubbed [texts] (one per [lines] entry) as a new caption track above [sourceTrackId]; the source track stays
     * below it and can be shown again. Verse captions keep their exact text and their lock, so they are never translated.
     */
    fun addTranslatedTrack(
        doc: ProjectDocument, sourceTrackId: String, newTrackId: String, lines: List<SubtitleCue>, texts: List<String>, newId: () -> String,
    ): ProjectDocument {
        val said = lines.zip(texts).associate { (cue, t) -> cue.startUs to t.trim() }
        val source = doc.timeline.track(sourceTrackId).sortedClips.filter { Captions.isCaption(it) && Captions.text(doc, it).isNotBlank() }
        val cues = source.map { c ->
            val own = Captions.text(doc, c)
            val text = if (Captions.isQuran(doc, c)) own else said[c.startUs]?.takeIf { it.isNotBlank() } ?: own
            SubtitleCue(c.startUs, c.endUs, text, Captions.speaker(doc, c))
        }
        val next = Captions.addTrackAbove(doc, sourceTrackId, newTrackId, cues, newId)
        val frames = doc.timeline.frameRate
        val verses = source.filter { Captions.isQuran(doc, it) }.associate { frames.snap(it.startUs) to doc.quranCaptions.getValue(it.mediaId) }
        if (verses.isEmpty()) return next
        val locked = next.timeline.track(newTrackId).clips.mapNotNull { c -> verses[c.startUs]?.let { c.mediaId to it } }
        return next.copy(quranCaptions = next.quranCaptions + locked)
    }
}
