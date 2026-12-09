package dev.itedit.core.project

/**
 * Which sources get a light preview copy (P2-06). Phones stutter when scrubbing 4K or high-frame-rate video
 * through several decoders at once, so those play from a 540p H.264 proxy in the editor. Export always reads
 * the original.
 */
object Proxies {

    /** Short side of a proxy, in pixels. */
    const val SHORT_SIDE = 540

    /** Above 1080p, or 720p and up at more than 60 fps. */
    fun needsProxy(ref: MediaRef): Boolean {
        if (ref.kind != MediaKind.VIDEO) return false
        val shortSide = minOf(ref.width, ref.height)
        return shortSide > FULL_HD || (shortSide >= HD && ref.frameRateMilli > MAX_SMOOTH_FPS_MILLI)
    }

    /** Proxy file name for a media item: stable, so a finished proxy is found again after a restart. */
    fun fileName(ref: MediaRef): String = "${ref.id.filter { it.isLetterOrDigit() || it == '-' }}.mp4"

    private const val FULL_HD = 1080
    private const val HD = 720
    private const val MAX_SMOOTH_FPS_MILLI = 61_000
}
