package dev.itedit.core.project

import kotlin.math.abs

/** What the app knows about a file it can see right now (from SAF or a folder scan). */
data class MediaCandidate(val uri: String, val displayName: String, val sizeBytes: Long, val durationUs: Long)

sealed interface MediaResolution {
    data class Bundled(val path: String) : MediaResolution
    data class Original(val uri: String) : MediaResolution
    data class Missing(val ref: MediaRef) : MediaResolution
}

/**
 * Decides where each media item is read from: bundled copy first, then the original URI, else Missing
 * (which triggers the relink sheet instead of a "Missing Media" failure).
 */
object MediaResolver {

    fun resolve(ref: MediaRef, bundleHas: (String) -> Boolean, uriReadable: (String) -> Boolean): MediaResolution = when {
        ref.bundledPath != null && bundleHas(ref.bundledPath) -> MediaResolution.Bundled(ref.bundledPath)
        uriReadable(ref.originalUri) -> MediaResolution.Original(ref.originalUri)
        else -> MediaResolution.Missing(ref)
    }

    /**
     * Rank relink candidates for a missing item, best first. Score: name match 3, exact size 4,
     * duration within 50 ms 3. Candidates scoring below 4 are dropped (name alone is not enough).
     */
    fun relinkCandidates(ref: MediaRef, candidates: List<MediaCandidate>): List<MediaCandidate> =
        candidates.map { it to score(ref, it) }
            .filter { it.second >= 4 }
            .sortedByDescending { it.second }
            .map { it.first }

    private fun score(ref: MediaRef, c: MediaCandidate): Int {
        var s = 0
        if (c.displayName.equals(ref.displayName, ignoreCase = true)) s += 3
        if (ref.sizeBytes > 0 && c.sizeBytes == ref.sizeBytes) s += 4
        if (ref.durationUs > 0 && c.durationUs > 0 && abs(c.durationUs - ref.durationUs) <= 50_000) s += 3
        return s
    }
}

/** Pure relink planning (P1-10): pick one candidate per missing item and rewrite the document. */
object Relink {

    /** Best candidate per missing media id; a file is never assigned to two items. */
    fun bestMatches(missing: List<MediaRef>, candidates: List<MediaCandidate>): Map<String, MediaCandidate> {
        val used = HashSet<String>()
        val out = LinkedHashMap<String, MediaCandidate>()
        for (ref in missing) {
            val pick = MediaResolver.relinkCandidates(ref, candidates).firstOrNull { it.uri !in used } ?: continue
            used += pick.uri
            out[ref.id] = pick
        }
        return out
    }

    /** Points each relinked item at its new file. A stale bundled copy reference is dropped. */
    fun apply(doc: ProjectDocument, links: Map<String, String>): ProjectDocument =
        doc.copy(media = doc.media.map { m -> links[m.id]?.let { m.copy(originalUri = it, bundledPath = null) } ?: m })

    /**
     * Copy of [doc] for preview, export and drawing (never saved): media point at their playable URIs, and
     * [missing] items are left out so their clips render as gaps and show as missing.
     */
    fun playable(doc: ProjectDocument, uris: Map<String, String>, missing: Set<String>): ProjectDocument =
        doc.copy(
            media = doc.media.filter { it.id !in missing }
                .map { m -> uris[m.id]?.let { m.copy(originalUri = it, bundledPath = null) } ?: m },
        )

    /** File name used for a collected copy inside the bundle's `media/` folder. */
    fun collectedName(ref: MediaRef): String {
        val ext = ref.displayName.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 5 }
        return if (ext != null) "${ref.id}.$ext" else ref.id
    }
}
