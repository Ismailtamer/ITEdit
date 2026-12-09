package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlinx.serialization.Serializable

/**
 * Caption look for one subtitle track. Sizes are fractions of the output height so they scale with resolution.
 * Colors are ARGB.
 */
@Serializable
data class SubtitleStyle(
    /** Font document URI from the font library; null means the system sans-serif. */
    val fontKey: String? = null,
    val sizeFraction: Float = 0.055f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val outlineColor: Int = 0xFF000000.toInt(),
    val outlineFraction: Float = 0.004f,
    /** Vertical center of the caption block, 0 = top, 1 = bottom. */
    val positionY: Float = 0.88f,
) {
    companion object {
        val SIZES = listOf(0.04f, 0.055f, 0.07f, 0.09f)
        val COLORS = listOf(0xFFFFFFFF, 0xFFFFE14D, 0xFF4DD2FF, 0xFFFF6B6B, 0xFF000000).map { it.toInt() }
    }
}

/**
 * Caption operations on a [ProjectDocument]. A caption is a clip on a subtitle track whose media id is
 * `subtitle:<captionId>`; its text is `captions[mediaId]`. Split halves share text until one is edited
 * (copy-on-write), so split and duplicate behave like they do for media clips.
 */
object Captions {

    fun isCaption(clip: Clip) = clip.mediaId.startsWith(ProjectDocument.SUBTITLE_MEDIA_PREFIX)

    fun text(doc: ProjectDocument, clip: Clip): String = doc.captions[clip.mediaId].orEmpty()

    /** Cues of one subtitle track in time order, ready for SRT/VTT export. */
    fun cues(doc: ProjectDocument, trackId: String): List<SubtitleCue> =
        doc.timeline.tracks.firstOrNull { it.id == trackId }?.sortedClips.orEmpty()
            .filter(::isCaption)
            .map { SubtitleCue(it.startUs, it.endUs, text(doc, it)) }

    /** The first subtitle track that has captions, else the first subtitle track. */
    fun primaryTrack(doc: ProjectDocument): Track? {
        val subs = doc.timeline.tracks.filter { it.kind == TrackKind.SUBTITLE }
        return subs.firstOrNull { t -> t.clips.any(::isCaption) } ?: subs.firstOrNull()
    }

    /**
     * Adds [cues] to the first unlocked subtitle track, snapped to frames. A cue overlapping the previous new cue
     * starts after it; a cue that would overlap an existing caption, or ends up shorter than one frame, is skipped.
     * Returns the doc and the number of cues added.
     */
    fun import(doc: ProjectDocument, cues: List<SubtitleCue>, newId: () -> String): Pair<ProjectDocument, Int> {
        val track = doc.timeline.tracks.firstOrNull { it.kind == TrackKind.SUBTITLE && !it.locked }
            ?: throw EditException("No unlocked subtitle track")
        val fr = doc.timeline.frameRate
        val existing = track.clips
        val clips = existing.toMutableList()
        val captions = doc.captions.toMutableMap()
        var lastEnd = 0L
        var added = 0
        for (cue in cues.sortedBy { it.startUs }) {
            val start = maxOf(fr.snap(cue.startUs), lastEnd)
            val end = fr.snap(cue.endUs)
            if (end <= start || existing.any { start < it.endUs && it.startUs < end }) continue
            val id = newId()
            val mediaId = ProjectDocument.SUBTITLE_MEDIA_PREFIX + id
            clips += Clip(id, mediaId, start, 0, end - start)
            captions[mediaId] = cue.text
            lastEnd = end
            added++
        }
        val timeline = doc.timeline.copy(tracks = doc.timeline.tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
        return doc.copy(timeline = timeline, captions = captions) to added
    }

    /** Adds one empty-text caption of [durationUs] at [atUs] on the first unlocked subtitle track. */
    fun add(doc: ProjectDocument, atUs: Long, durationUs: Long, text: String, newId: () -> String): ProjectDocument {
        val (next, added) = import(doc, listOf(SubtitleCue(atUs, atUs + durationUs, text)), newId)
        if (added == 0) throw EditException("No room for a caption here")
        return next
    }

    /** Sets a caption's text. If another clip shares its text (after split or duplicate), it gets its own copy. */
    fun setText(doc: ProjectDocument, clipId: String, text: String, newId: () -> String): ProjectDocument {
        val clips = doc.timeline.tracks.flatMap { it.clips }
        val clip = clips.firstOrNull { it.id == clipId && isCaption(it) } ?: throw EditException("Not a caption")
        val track = doc.timeline.tracks.first { t -> t.clips.any { it.id == clipId } }
        if (track.locked) throw EditException("Track ${track.id} is locked")
        val shared = clips.count { it.mediaId == clip.mediaId } > 1
        if (!shared) return doc.copy(captions = doc.captions + (clip.mediaId to text))
        val mediaId = ProjectDocument.SUBTITLE_MEDIA_PREFIX + newId()
        val timeline = doc.timeline.copy(
            tracks = doc.timeline.tracks.map { t ->
                t.copy(clips = t.clips.map { if (it.id == clipId) it.copy(mediaId = mediaId) else it })
            },
        )
        return doc.copy(timeline = timeline, captions = doc.captions + (mediaId to text))
    }

    fun style(doc: ProjectDocument, trackId: String): SubtitleStyle = doc.subtitleStyles[trackId] ?: SubtitleStyle()

    fun setStyle(doc: ProjectDocument, trackId: String, style: SubtitleStyle): ProjectDocument =
        doc.copy(subtitleStyles = doc.subtitleStyles + (trackId to style))

    /** Drops text no clip uses any more (after deletes). Run on save. */
    fun prune(doc: ProjectDocument): ProjectDocument {
        val used = doc.timeline.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.mediaId } }
        val kept = doc.captions.filterKeys { it in used }
        return if (kept.size == doc.captions.size) doc else doc.copy(captions = kept)
    }
}
