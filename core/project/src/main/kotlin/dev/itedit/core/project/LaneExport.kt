package dev.itedit.core.project

import dev.itedit.core.timeline.TrackKind

/** Export of one lane on its own: the document reduced to that lane, so [RenderPlan.from] renders only it. */
object LaneExport {
    data class Lane(val trackId: String, val kind: TrackKind, val label: String, val durationUs: Long)

    /** Video, overlay and audio lanes that have clips, named "Video 1", "Overlay 2", "Audio 1"... in timeline order. */
    fun lanes(doc: ProjectDocument): List<Lane> {
        val seen = HashMap<TrackKind, Int>()
        return doc.timeline.tracks.mapNotNull { t ->
            if (t.kind != TrackKind.VIDEO && t.kind != TrackKind.OVERLAY && t.kind != TrackKind.AUDIO) return@mapNotNull null
            val n = (seen[t.kind] ?: 0) + 1
            seen[t.kind] = n
            if (t.clips.isEmpty()) return@mapNotNull null
            val name = when (t.kind) { TrackKind.VIDEO -> "Video"; TrackKind.OVERLAY -> "Overlay"; else -> "Audio" }
            Lane(t.id, t.kind, "$name $n", t.clips.maxOf { it.endUs })
        }
    }

    /** [doc] with only [trackId]; an overlay becomes the main video lane. Muting is ignored: the user asked for this lane. */
    fun only(doc: ProjectDocument, trackId: String): ProjectDocument {
        val track = doc.timeline.tracks.firstOrNull { it.id == trackId } ?: return doc
        val solo = track.copy(
            kind = if (track.kind == TrackKind.OVERLAY) TrackKind.VIDEO else track.kind,
            muted = false,
        )
        return doc.copy(timeline = doc.timeline.copy(tracks = listOf(solo)))
    }
}
