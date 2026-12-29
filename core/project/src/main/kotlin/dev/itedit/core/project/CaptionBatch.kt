package dev.itedit.core.project

import dev.itedit.core.project.Captions.withSpeakerOf
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.FrameRate
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.US_PER_SECOND

/**
 * Batch caption edits for the caption list (merge up/down, split, shift, delete), as pure functions on a
 * [ProjectDocument]. They only touch the subtitle track that holds the given captions and never ripple, so
 * video and audio stay where they are. Every result keeps the track invariants: frame-snapped, no overlaps.
 */
object CaptionBatch {

    /** Merges each selected caption into the caption above it, in time order (so a selected run collapses into one). */
    fun mergeUp(doc: ProjectDocument, clipIds: Collection<String>): ProjectDocument =
        ordered(doc, clipIds).fold(doc) { d, id ->
            val (track, clip) = caption(d, id)
            val prev = captionsOf(track).lastOrNull { it.startUs < clip.startUs } ?: return@fold d
            merge(d, track, prev, clip)
        }

    /** Merges each selected caption with the caption below it, latest first (so a selected run collapses into one). */
    fun mergeDown(doc: ProjectDocument, clipIds: Collection<String>): ProjectDocument =
        ordered(doc, clipIds).asReversed().fold(doc) { d, id ->
            val (track, clip) = caption(d, id)
            val next = captionsOf(track).firstOrNull { it.startUs > clip.startUs } ?: return@fold d
            merge(d, track, clip, next)
        }

    /**
     * Splits one caption at [atUs] (snapped to a frame). The text is cut at [textCut] (a character index, e.g. the
     * cursor) when given, else at the word break closest to the same fraction of the text as [atUs] is of the time.
     * Returns the doc and the new second half's clip id.
     */
    fun split(doc: ProjectDocument, clipId: String, atUs: Long, newId: () -> String, textCut: Int? = null): Pair<ProjectDocument, String> {
        val (track, clip) = caption(doc, clipId)
        if (Captions.isQuran(doc, clip)) throw EditException("Verse captions can't be split: add the verses again with fewer words per line")
        val cut = doc.timeline.frameRate.snap(atUs)
        if (cut <= clip.startUs || cut >= clip.endUs) throw EditException("Put the playhead inside the caption to split it")
        val text = Captions.text(doc, clip)
        val at = (textCut ?: wordBreakNear(text, (cut - clip.startUs).toDouble() / clip.durationUs)).coerceIn(0, text.length)
        val id = newId()
        val mediaId = ProjectDocument.SUBTITLE_MEDIA_PREFIX + newId()
        val left = clip.copy(sourceStartUs = 0, sourceEndUs = cut - clip.startUs)
        val right = Clip(id, mediaId, cut, 0, clip.endUs - cut)
        // The left half gets its own text entry too, so a shared (duplicated) caption elsewhere keeps its text.
        val leftMedia = ProjectDocument.SUBTITLE_MEDIA_PREFIX + newId()
        val next = replace(doc, track, remove = setOf(clip.id), add = listOf(left.copy(mediaId = leftMedia), right))
        return next.copy(
            captions = next.captions + (leftMedia to text.substring(0, at).trim()) + (mediaId to text.substring(at).trim()),
        ).withSpeakerOf(clip.mediaId, leftMedia, mediaId) to id
    }

    /** Splits each selected caption at its middle frame. Captions shorter than two frames are left alone. */
    fun splitInHalf(doc: ProjectDocument, clipIds: Collection<String>, newId: () -> String): ProjectDocument {
        val fr = doc.timeline.frameRate
        return ordered(doc, clipIds).fold(doc) { d, id ->
            val (_, clip) = caption(d, id)
            val mid = fr.snap(clip.startUs + clip.durationUs / 2)
            if (mid <= clip.startUs || mid >= clip.endUs || Captions.isQuran(d, clip)) d else split(d, id, mid, newId).first
        }
    }

    /** Moves the selected captions by whole [frames] (negative = earlier). Fails if they would overlap others or go before 0. */
    fun shift(doc: ProjectDocument, clipIds: Collection<String>, frames: Long): ProjectDocument {
        if (clipIds.isEmpty() || frames == 0L) return doc
        val fr = doc.timeline.frameRate
        val ids = clipIds.toSet()
        val tracks = doc.timeline.tracks.map { t ->
            if (t.clips.none { it.id in ids && Captions.isCaption(it) }) return@map t
            requireUnlocked(t)
            val moved = t.clips.map { c ->
                if (c.id !in ids || !Captions.isCaption(c)) return@map c
                val start = fr.timeOfFrame(frameNear(fr, c.startUs) + frames)
                if (start < 0) throw EditException("Captions can't start before 0:00")
                c.copy(startUs = start)
            }
            val sorted = moved.sortedBy { it.startUs }
            if (sorted.zipWithNext().any { (a, b) -> b.startUs < a.endUs }) throw EditException("Shift would overlap another caption")
            t.copy(clips = moved)
        }
        return doc.copy(timeline = doc.timeline.copy(tracks = tracks))
    }

    /**
     * Sets [clipId]'s text to [text]; with [applyToAll] every other caption on an unlocked track that says exactly
     * what this one said before gets the same new text (timings never change).
     */
    fun setText(doc: ProjectDocument, clipId: String, text: String, applyToAll: Boolean, newId: () -> String): ProjectDocument {
        val old = doc.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == clipId && Captions.isCaption(it) }
            ?.let { Captions.text(doc, it) }
        var out = Captions.setText(doc, clipId, text, newId)
        if (!applyToAll || old == null) return out
        val same = doc.timeline.tracks.filterNot { it.locked }.flatMap { it.clips }
            .filter { it.id != clipId && Captions.isCaption(it) && Captions.text(doc, it) == old }
        same.forEach { out = Captions.setText(out, it.id, text, newId) }
        return out
    }

    /** Deletes the selected captions without rippling anything. */
    fun delete(doc: ProjectDocument, clipIds: Collection<String>): ProjectDocument {
        val ids = clipIds.toSet()
        val tracks = doc.timeline.tracks.map { t ->
            if (t.clips.none { it.id in ids && Captions.isCaption(it) }) return@map t
            requireUnlocked(t)
            t.copy(clips = t.clips.filterNot { it.id in ids && Captions.isCaption(it) })
        }
        return Captions.prune(doc.copy(timeline = doc.timeline.copy(tracks = tracks)))
    }

    /**
     * Joins two caption texts. Two single lines stay as two lines; anything longer is joined with a space so
     * merged captions don't grow into a tall block.
     */
    internal fun joinText(a: String, b: String): String {
        val x = a.trim()
        val y = b.trim()
        if (x.isEmpty()) return y
        if (y.isEmpty()) return x
        return if (x.lines().size + y.lines().size <= 2) "$x\n$y" else "$x $y"
    }

    /** Whole frames closest to [seconds], for shift buttons given in time. */
    fun framesIn(fr: FrameRate, seconds: Double): Long = kotlin.math.round(seconds * fr.fps).toLong()

    /**
     * Index of the space closest to [fraction] of [text], or [fraction] of the length when there is no space
     * (moved off the middle of a surrogate pair so emoji are never cut in half).
     */
    internal fun wordBreakNear(text: String, fraction: Double): Int {
        val target = (text.length * fraction).toInt().coerceIn(0, text.length)
        val breaks = text.indices.filter { text[it].isWhitespace() }
        breaks.minByOrNull { kotlin.math.abs(it - target) }?.let { return it }
        return if (target in 1 until text.length && Character.isLowSurrogate(text[target])) target - 1 else target
    }

    /** Frame whose start is nearest [timeUs]; unlike FrameRate.frameAt it is exact for frame starts rounded down. */
    private fun frameNear(fr: FrameRate, timeUs: Long): Long {
        val den = US_PER_SECOND * fr.denominator
        return Math.floorDiv(2 * timeUs * fr.numerator + den, 2 * den)
    }

    private fun merge(doc: ProjectDocument, track: Track, first: Clip, second: Clip): ProjectDocument {
        if (Captions.isQuran(doc, first) || Captions.isQuran(doc, second)) return doc
        // Reuse the first caption's text entry only if nothing else (on any track) shares it.
        val uses = doc.timeline.tracks.sumOf { t -> t.clips.count { it.mediaId == first.mediaId } }
        val mediaId = first.mediaId.takeIf { uses == 1 }
            ?: (ProjectDocument.SUBTITLE_MEDIA_PREFIX + first.id + "+" + second.id)
        val merged = first.copy(mediaId = mediaId, sourceStartUs = 0, sourceEndUs = second.endUs - first.startUs)
        // Halves of a timeline split share one text until edited; merging them back must not repeat it.
        val text = if (first.mediaId == second.mediaId) Captions.text(doc, first)
        else joinText(Captions.text(doc, first), Captions.text(doc, second))
        val next = replace(doc, track, remove = setOf(first.id, second.id), add = listOf(merged))
        return Captions.prune(next.copy(captions = next.captions + (mediaId to text)).withSpeakerOf(first.mediaId, mediaId))
    }

    private fun replace(doc: ProjectDocument, track: Track, remove: Set<String>, add: List<Clip>): ProjectDocument {
        val clips = track.clips.filterNot { it.id in remove } + add
        val timeline = doc.timeline.copy(tracks = doc.timeline.tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
        return doc.copy(timeline = timeline)
    }

    private fun captionsOf(track: Track): List<Clip> = track.sortedClips.filter(Captions::isCaption)

    private fun caption(doc: ProjectDocument, clipId: String): Pair<Track, Clip> {
        val (track, clip) = doc.timeline.findClip(clipId)
        if (!Captions.isCaption(clip)) throw EditException("Not a caption")
        requireUnlocked(track)
        return track to clip
    }

    /** Selected caption ids in time order; ids that no longer exist are dropped. */
    private fun ordered(doc: ProjectDocument, clipIds: Collection<String>): List<String> {
        val ids = clipIds.toSet()
        return doc.timeline.tracks.flatMap { it.clips }.filter { it.id in ids && Captions.isCaption(it) }
            .sortedBy { it.startUs }.map { it.id }
    }

    private fun requireUnlocked(track: Track) {
        if (track.locked) throw EditException("Track ${track.id} is locked")
    }
}
