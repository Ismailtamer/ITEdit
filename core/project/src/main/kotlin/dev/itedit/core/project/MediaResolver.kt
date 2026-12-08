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
