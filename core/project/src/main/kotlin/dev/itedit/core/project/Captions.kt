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
    /** Put "Speaker: " before captions that have a speaker, on the video and in exported files. */
    val showSpeakers: Boolean = true,
    /** Word-synced animation (karaoke, cloud...), timed by [CaptionWords]. Fields below are additive: no schema bump. */
    val wordFx: WordFx = WordFx.NONE,
    /** Word effect adjustments: [fxSpeed] (x), [fxStrength] (x, how far it moves, scales or glows), [fxDirection] (WordAnimation.DIR_*, 0 = the effect's own). */
    val fxSpeed: Float = 1f,
    val fxStrength: Float = 1f,
    val fxDirection: Int = 0,
    /** Words per screen; 0 shows the whole caption at once. */
    val wordsOnScreen: Int = 0,
    /** Color of the spoken word (highlight, karaoke fill, box). */
    val highlightColor: Int = 0xFFFFE14D.toInt(),
    /** Rounded box behind the whole caption, or null. */
    val boxColor: Int? = null,
    val shadow: Boolean = false,
    /** Soft colored glow around the letters (neon), or null. */
    val glowColor: Int? = null,
    /** Fill fades from [color] at the top to this color at the bottom, or null for a flat fill. */
    val gradientColor: Int? = null,
    /** Upper-case Latin text (Arabic has no case, so it is unaffected). */
    val uppercase: Boolean = false,
    /** Style library id this look came from, for the picker's selection mark. */
    val presetId: String? = null,
) {
    companion object {
        val SIZES = listOf(0.04f, 0.055f, 0.07f, 0.09f)
        val COLORS = listOf(0xFFFFFFFF, 0xFFFFE14D, 0xFF4DD2FF, 0xFFFF6B6B, 0xFF000000).map { it.toInt() }
    }
}

/**
 * Where one caption sits, set by dragging it on the preview. [x]/[y] are the block centre as fractions of the
 * frame, [scale] multiplies the track style's size, [rotation] is degrees. Without one a caption follows its track style.
 */
@Serializable
data class CaptionPlacement(val x: Float = 0.5f, val y: Float = 0.88f, val scale: Float = 1f, val rotation: Float = 0f)

/**
 * Caption operations on a [ProjectDocument]. A caption is a clip on a subtitle track whose media id is
 * `subtitle:<captionId>`; its text is `captions[mediaId]`. Split halves share text until one is edited
 * (copy-on-write), so split and duplicate behave like they do for media clips.
 */
object Captions {

    fun isCaption(clip: Clip) = clip.mediaId.startsWith(ProjectDocument.SUBTITLE_MEDIA_PREFIX)

    fun text(doc: ProjectDocument, clip: Clip): String = doc.captions[clip.mediaId].orEmpty()

    fun speaker(doc: ProjectDocument, clip: Clip): String? = doc.captionSpeakers[clip.mediaId]

    /** What the viewer sees: [text] (or the caption's own), after "Speaker: " when the track shows speakers. */
    fun displayText(doc: ProjectDocument, trackId: String, clip: Clip, text: String = text(doc, clip)): String {
        val who = speaker(doc, clip)
        return if (who.isNullOrBlank() || text.isBlank() || !style(doc, trackId).showSpeakers) text else "$who: $text"
    }

    /** Cues of one subtitle track in time order, ready for SRT/VTT export and burn-in (speaker shown per style). */
    fun cues(doc: ProjectDocument, trackId: String): List<SubtitleCue> =
        doc.timeline.tracks.firstOrNull { it.id == trackId }?.sortedClips.orEmpty()
            .filter(::isCaption)
            .map { SubtitleCue(it.startUs, it.endUs, displayText(doc, trackId, it), speaker(doc, it)) }

    /** Cues of one subtitle track with their own text (no speaker prefix), for editing tools (N-32). */
    fun rawCues(doc: ProjectDocument, trackId: String): List<SubtitleCue> =
        doc.timeline.tracks.firstOrNull { it.id == trackId }?.sortedClips.orEmpty()
            .filter(::isCaption)
            .map { SubtitleCue(it.startUs, it.endUs, text(doc, it), speaker(doc, it)) }

    /**
     * Replaces every caption on [trackId] with [cues] (timing tools, find and replace, QA fixes: N-32), keeping the
     * track and its style. Same snapping and overlap rules as [import]. Returns the doc and how many cues fit.
     */
    fun replaceCues(doc: ProjectDocument, trackId: String, cues: List<SubtitleCue>, newId: () -> String): Pair<ProjectDocument, Int> {
        val track = doc.timeline.tracks.firstOrNull { it.id == trackId && it.kind == TrackKind.SUBTITLE }
            ?: throw EditException("No subtitle track $trackId")
        if (track.locked) throw EditException("Track ${track.id} is locked")
        val cleared = doc.copy(
            timeline = doc.timeline.copy(tracks = doc.timeline.tracks.map { if (it.id == trackId) it.copy(clips = it.clips.filterNot(::isCaption)) else it }),
        )
        val (next, added) = import(cleared, cues, newId, trackId)
        return prune(next) to added
    }

    /** Speaker labels in use, in order of first appearance. */
    fun speakers(doc: ProjectDocument): List<String> =
        doc.timeline.tracks.flatMap { it.sortedClips }.filter(::isCaption).mapNotNull { speaker(doc, it) }.distinct()

    /** Sets (or with null/blank, clears) the speaker of [clipIds]. Shared text entries get their own copy first. */
    fun setSpeaker(doc: ProjectDocument, clipIds: Collection<String>, speaker: String?, newId: () -> String): ProjectDocument =
        clipIds.fold(doc) { d, id ->
            val clip = d.timeline.tracks.flatMap { it.clips }.firstOrNull { it.id == id && isCaption(it) } ?: return@fold d
            val owned = setText(d, id, text(d, clip), newId)
            val mediaId = owned.timeline.tracks.flatMap { it.clips }.first { it.id == id }.mediaId
            val label = speaker?.trim()?.ifEmpty { null }
            owned.copy(captionSpeakers = if (label == null) owned.captionSpeakers - mediaId else owned.captionSpeakers + (mediaId to label))
        }

    /** The look of [clip]'s speaker, or null when it has none or the speaker has no own look. */
    fun lookOf(doc: ProjectDocument, clip: Clip): SpeakerLook? =
        speaker(doc, clip)?.let { doc.speakerLooks[it] }?.takeUnless { it.isDefault }

    /** Sets the look of speaker [who]; a default look removes the entry. */
    fun setSpeakerLook(doc: ProjectDocument, who: String, look: SpeakerLook): ProjectDocument =
        doc.copy(speakerLooks = if (look.isDefault) doc.speakerLooks - who else doc.speakerLooks + (who to look))

    /** Renames speaker [from] to [to] on every caption; a blank [to] removes the label. */
    fun renameSpeaker(doc: ProjectDocument, from: String, to: String): ProjectDocument {
        val label = to.trim()
        val next = doc.captionSpeakers.mapNotNull { (k, v) -> if (v != from) k to v else if (label.isEmpty()) null else k to label }.toMap()
        val looks = doc.speakerLooks[from]?.let { l ->
            doc.speakerLooks - from + if (label.isEmpty() || label in doc.speakerLooks) emptyMap() else mapOf(label to l)
        } ?: doc.speakerLooks
        return doc.copy(captionSpeakers = next, speakerLooks = looks)
    }

    /**
     * Captions a multi-select points at (translate or clean up just those): the selected captions on the first
     * track that has any, else the [primaryTrack] captions overlapping a selected video, audio or text clip in time.
     * An empty [ids] means every caption on the primary track. Returns the track and its caption clips in time order.
     */
    fun pick(doc: ProjectDocument, ids: Set<String>): Pair<Track, List<Clip>>? {
        val chosen = doc.timeline.tracks.firstOrNull { t -> t.kind == TrackKind.SUBTITLE && t.clips.any { it.id in ids && isCaption(it) } }
        val track = chosen ?: primaryTrack(doc) ?: return null
        val spans = doc.timeline.tracks.flatMap { it.clips }.filter { it.id in ids && !isCaption(it) }
        val clips = track.sortedClips.filter { c ->
            isCaption(c) && when {
                chosen != null -> c.id in ids
                ids.isEmpty() -> true
                else -> spans.any { s -> c.startUs < s.endUs && s.startUs < c.endUs }
            }
        }
        return track to clips
    }

    /**
     * The active primary subtitle track: first unmuted subtitle track with captions, else first unmuted subtitle
     * track, else fallback to first subtitle track with captions or first subtitle track (so muting a top
     * translated track immediately reveals the track below it).
     */
    fun primaryTrack(doc: ProjectDocument): Track? {
        val subs = doc.timeline.tracks.filter { it.kind == TrackKind.SUBTITLE }
        val unmuted = subs.filterNot { it.muted }
        return unmuted.firstOrNull { t -> t.clips.any(::isCaption) }
            ?: unmuted.firstOrNull()
            ?: subs.firstOrNull { t -> t.clips.any(::isCaption) }
            ?: subs.firstOrNull()
    }

    /**
     * Unmuted subtitle tracks with captions in display order: index 0 is the primary/bottom layer and index 1 (when
     * bilingual mode is active) is the secondary layer stacked above it (or split to top).
     *
     * Because [addTrackAbove] inserts translated tracks at a lower index in [Timeline.tracks] (above the source track
     * in the timeline stack), reversing the top 2 active tracks keeps the lower/source track at index 0 (bottom) and
     * places the upper/translated track at index 1 (stacked right above it).
     */
    fun visibleTracks(doc: ProjectDocument): List<Track> {
        if (doc.bilingualMode == BilingualMode.SINGLE) {
            return listOfNotNull(primaryTrack(doc)?.takeIf { !it.muted && it.clips.any(::isCaption) })
        }
        val active = doc.timeline.tracks.filter { it.kind == TrackKind.SUBTITLE && !it.muted && it.clips.any(::isCaption) }
        return active.take(2).reversed()
    }

    /**
     * Adds [cues] to the first unlocked subtitle track (or [trackId] when it is an unlocked one), snapped to frames. A cue overlapping the previous new cue
     * starts after it; a cue that would overlap an existing caption, or ends up shorter than one frame, is skipped.
     * Returns the doc and the number of cues added.
     */
    fun import(doc: ProjectDocument, cues: List<SubtitleCue>, newId: () -> String, trackId: String? = null): Pair<ProjectDocument, Int> {
        val track = doc.timeline.tracks.let { ts -> ts.getOrNull(ts.preferredIndex(trackId) { it.kind == TrackKind.SUBTITLE && !it.locked }) }
            ?: throw EditException("No unlocked subtitle track")
        val fr = doc.timeline.frameRate
        val existing = track.clips
        val clips = existing.toMutableList()
        val captions = doc.captions.toMutableMap()
        val speakers = doc.captionSpeakers.toMutableMap()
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
            cue.speaker?.takeIf { it.isNotBlank() }?.let { speakers[mediaId] = it }
            lastEnd = end
            added++
        }
        val timeline = doc.timeline.copy(tracks = doc.timeline.tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
        return doc.copy(timeline = timeline, captions = captions, captionSpeakers = speakers) to added
    }

    /**
     * Puts [cues] on a new subtitle track [newTrackId] just above [sourceTrackId], with the same look, so it becomes
     * the shown track while the source track stays as it was (e.g. a translation that keeps the original).
     */
    fun addTrackAbove(doc: ProjectDocument, sourceTrackId: String, newTrackId: String, cues: List<SubtitleCue>, newId: () -> String): ProjectDocument {
        val tracks = doc.timeline.tracks
        val at = tracks.indexOfFirst { it.id == sourceTrackId && it.kind == TrackKind.SUBTITLE }
        if (at < 0) throw EditException("No subtitle track $sourceTrackId")
        if (tracks.any { it.id == newTrackId }) throw EditException("Track $newTrackId exists")
        val withTrack = doc.copy(
            timeline = doc.timeline.copy(tracks = tracks.toMutableList().apply { add(at, Track(newTrackId, TrackKind.SUBTITLE)) }),
            subtitleStyles = doc.subtitleStyles + (newTrackId to style(doc, sourceTrackId)),
            translatedTracks = doc.translatedTracks + newTrackId,
        )
        val (imported, _) = import(withTrack, cues, newId, newTrackId)
        val sourceClips = doc.timeline.track(sourceTrackId).sortedClips.filter(::isCaption)
        val newClips = imported.timeline.track(newTrackId).sortedClips.filter(::isCaption)
        val pairs = imported.captionPairs.toMutableMap()
        for (nc in newClips) {
            sourceClips.firstOrNull { it.startUs == nc.startUs && it.endUs == nc.endUs }?.let { sc ->
                pairs[nc.id] = sc.id
            }
        }
        return imported.copy(captionPairs = pairs)
    }

    /** Toggles whether a caption clip is locked against regeneration/re-translation. */
    fun setLocked(doc: ProjectDocument, clipId: String, locked: Boolean): ProjectDocument =
        doc.copy(captionLocks = if (locked) doc.captionLocks + clipId else doc.captionLocks - clipId)

    /** Returns the paired counterpart caption clip id (source <-> translation), if linked. */
    fun pairedClipId(doc: ProjectDocument, clipId: String): String? =
        doc.captionPairs[clipId] ?: doc.captionPairs.entries.firstOrNull { it.value == clipId }?.key

    /**
     * Adds each translated track in [tracks] above [sourceTrackId]. Keeps [sourceTrackId] and the first translated
     * track unmuted (so two languages display stacked immediately) and sets `muted = true` on the 2nd+ translated
     * tracks (tracks 3+ total) so the screen never clutters.
     */
    fun addTranslatedTracks(
        doc: ProjectDocument,
        sourceTrackId: String,
        tracks: List<Pair<String, List<SubtitleCue>>>,
        newId: () -> String,
    ): ProjectDocument {
        if (doc.timeline.tracks.none { it.id == sourceTrackId && it.kind == TrackKind.SUBTITLE }) {
            throw EditException("No subtitle track $sourceTrackId")
        }
        if (tracks.isEmpty()) return doc
        var cur = doc.copy(
            timeline = doc.timeline.copy(
                tracks = doc.timeline.tracks.map { if (it.id == sourceTrackId) it.copy(muted = false) else it },
            ),
        )
        tracks.forEachIndexed { index, (newTrackId, cues) ->
            cur = addTrackAbove(cur, sourceTrackId, newTrackId, cues, newId)
            if (index >= 1) {
                cur = cur.copy(
                    timeline = cur.timeline.copy(
                        tracks = cur.timeline.tracks.map { if (it.id == newTrackId) it.copy(muted = true) else it },
                    ),
                )
            }
        }
        return cur
    }

    /** Adds one empty-text caption of [durationUs] at [atUs] on the first unlocked subtitle track, or [trackId]. */
    fun add(doc: ProjectDocument, atUs: Long, durationUs: Long, text: String, newId: () -> String, trackId: String? = null): ProjectDocument {
        val (next, added) = import(doc, listOf(SubtitleCue(atUs, atUs + durationUs, text)), newId, trackId)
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
        return doc.copy(timeline = timeline, captions = doc.captions + (mediaId to text)).withSpeakerOf(clip.mediaId, mediaId)
    }

    /** Copies the speaker of caption media [from] (if any) to the new media ids [to]. */
    internal fun ProjectDocument.withSpeakerOf(from: String, vararg to: String): ProjectDocument {
        val who = captionSpeakers[from] ?: return this
        return copy(captionSpeakers = captionSpeakers + to.map { it to who })
    }

    /** A caption's own placement (by clip id, so split halves move independently), or null to follow the track style. */
    fun placement(doc: ProjectDocument, clipId: String): CaptionPlacement? = doc.captionPlacements[clipId]

    /** Sets (or with null clears) the placement of one caption only. */
    fun setPlacement(doc: ProjectDocument, clipId: String, placement: CaptionPlacement?): ProjectDocument =
        doc.copy(captionPlacements = if (placement == null) doc.captionPlacements - clipId else doc.captionPlacements + (clipId to placement))

    /** After an edit, caption clips that are new (split halves, duplicates) inherit the placement of the clip sharing their text. */
    fun inheritPlacements(before: ProjectDocument, after: ProjectDocument): ProjectDocument {
        if (before.captionPlacements.isEmpty()) return after
        val known = before.timeline.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.id } }
        val byMedia = before.timeline.tracks.flatMap { it.clips }.filter { isCaption(it) && it.id in before.captionPlacements }
            .associate { it.mediaId to before.captionPlacements.getValue(it.id) }
        val fresh = after.timeline.tracks.flatMap { it.clips }
            .filter { isCaption(it) && it.id !in known && it.id !in after.captionPlacements }
            .mapNotNull { c -> byMedia[c.mediaId]?.let { c.id to it } }
        return if (fresh.isEmpty()) after else after.copy(captionPlacements = after.captionPlacements + fresh)
    }

    /** Copies [fromClipId]'s placement to every other caption on its track ("apply to all"). */
    fun applyPlacementToTrack(doc: ProjectDocument, fromClipId: String): ProjectDocument {
        val track = doc.timeline.tracks.firstOrNull { t -> t.clips.any { it.id == fromClipId } } ?: return doc
        val p = doc.captionPlacements[fromClipId]
        return track.clips.filter(::isCaption).fold(doc) { d, c -> setPlacement(d, c.id, p) }
    }

    fun style(doc: ProjectDocument, trackId: String): SubtitleStyle = doc.subtitleStyles[trackId] ?: SubtitleStyle()

    fun setStyle(doc: ProjectDocument, trackId: String, style: SubtitleStyle): ProjectDocument =
        doc.copy(subtitleStyles = doc.subtitleStyles + (trackId to style))

    /** Drops text no clip uses any more (after deletes). Run on save. */
    fun prune(doc: ProjectDocument): ProjectDocument {
        val used = doc.timeline.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.mediaId } }
        val kept = doc.captions.filterKeys { it in used }
        val speakers = doc.captionSpeakers.filterKeys { it in used }
        return if (kept.size == doc.captions.size && speakers.size == doc.captionSpeakers.size) doc
        else doc.copy(captions = kept, captionSpeakers = speakers)
    }
}
