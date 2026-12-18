package dev.itedit.core.timeline

/**
 * Linked clips (any lanes): split at one time and delete together, e.g. captions with their video or audio.
 * Clips on locked lanes are skipped, so a stale or locked group never fails the whole edit.
 */
object Links {
    /** Ids of every clip sharing a link with [clipId], including itself (just itself if not linked). */
    fun group(timeline: Timeline, clipId: String): Set<String> {
        val link = timeline.findClip(clipId).second.linkId ?: return setOf(clipId)
        return timeline.tracks.flatMap { it.clips }.filter { it.linkId == link }.mapTo(LinkedHashSet()) { it.id }
    }

    /** Links the clips in [ids] (on unlocked lanes) into one group; needs at least two. */
    fun link(timeline: Timeline, ids: Set<String>, linkId: String): Timeline {
        val ok = Batch.editable(timeline, ids).toSet()
        if (ok.size < 2) throw EditException("Pick at least two clips on unlocked lanes to link")
        return mapClips(timeline) { if (it.id in ok) it.copy(linkId = linkId) else it }
    }

    /** Removes the whole group of every clip in [ids] (locked lanes too: only the link goes, nothing moves). */
    fun unlink(timeline: Timeline, ids: Set<String>): Timeline {
        val links = timeline.tracks.flatMap { it.clips }.filter { it.id in ids }.mapNotNullTo(HashSet()) { it.linkId }
        return mapClips(timeline) { if (it.linkId in links) it.copy(linkId = null) else it }
    }

    /**
     * Splits [clipId] and every linked clip that spans [atUs]. The right-hand parts form a new group
     * (their own link id from [newLink]); the left-hand parts keep the old one.
     */
    fun split(timeline: Timeline, clipId: String, atUs: Long, newId: () -> String, newLink: () -> String): Timeline {
        val members = group(timeline, clipId)
        if (members.size == 1) return Edits.split(timeline, clipId, atUs, newId())
        val cut = timeline.frameRate.snap(atUs)
        val rights = ArrayList<String>()
        var t = timeline
        for (id in members) {
            val (track, c) = t.findClip(id)
            if (id != clipId && (track.locked || cut <= c.startUs || cut >= c.endUs)) continue
            val rid = newId()
            t = Edits.split(t, id, atUs, rid)
            rights += rid
        }
        val link = newLink()
        return mapClips(t) { if (it.id in rights) it.copy(linkId = link) else it }
    }

    /** Deletes [clipId] and its linked clips on unlocked lanes. */
    fun delete(timeline: Timeline, clipId: String): Timeline =
        if (group(timeline, clipId).size == 1) Edits.delete(timeline, clipId) else Batch.delete(timeline, group(timeline, clipId))

    private fun mapClips(t: Timeline, f: (Clip) -> Clip): Timeline =
        t.copy(tracks = t.tracks.map { tr -> tr.copy(clips = tr.clips.map(f)) })
}
