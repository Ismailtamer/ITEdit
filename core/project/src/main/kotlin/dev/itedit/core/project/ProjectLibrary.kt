package dev.itedit.core.project

import dev.itedit.core.timeline.TrackKind
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Which list the home screen shows. */
enum class LibraryView { PROJECTS, TEMPLATES, TRASH }

enum class LibrarySort { EDITED, CREATED, NAME, DURATION }

/** Date groups of the home list when sorted by last edit. */
enum class LibrarySection { TODAY, PAST_30_DAYS, OLDER }

/** One project as the home screen knows it (from the recents table, not the bundle). */
data class LibraryItem(
    val id: String,
    val name: String,
    val bundleUri: String,
    /** Library folder; [ProjectLibrary.DEFAULT_FOLDER] = Default. Only a label, the bundle stays where it is. */
    val folder: String,
    val editedAtMs: Long,
    val createdAtMs: Long,
    val durationUs: Long,
    val trashedAtMs: Long? = null,
    val isTemplate: Boolean = false,
)

data class LibraryGroup(val section: LibrarySection?, val items: List<LibraryItem>)

/** Pure rules of the home screen: what shows where, in which order, and how it is labelled. */
object ProjectLibrary {
    const val DEFAULT_FOLDER = ""

    /** Trashed projects are kept this long, then removed for good. */
    const val TRASH_DAYS = 30

    /** True when something trashed at [trashedAtMs] has been in the trash for [TRASH_DAYS] or more. */
    fun isExpired(trashedAtMs: Long, nowMs: Long): Boolean = nowMs - trashedAtMs >= TRASH_DAYS * 86_400_000L

    /** Whole days left before a project trashed at [trashedAtMs] is removed (0 on the last day). */
    fun daysLeft(trashedAtMs: Long, nowMs: Long): Int =
        ((TRASH_DAYS * 86_400_000L - (nowMs - trashedAtMs) + 86_399_999L) / 86_400_000L).toInt().coerceIn(0, TRASH_DAYS)

    /**
     * The groups to show for [view]. [folder] null = every folder. Sorting by [LibrarySort.EDITED] in the
     * projects view groups by [LibrarySection]; everything else is one group without a header.
     */
    fun arrange(
        items: List<LibraryItem>,
        view: LibraryView,
        folder: String?,
        query: String,
        sort: LibrarySort,
        nowMs: Long,
        zone: ZoneId,
    ): List<LibraryGroup> {
        val shown = items.filter { item ->
            when (view) {
                LibraryView.TRASH -> item.trashedAtMs != null
                LibraryView.TEMPLATES -> item.trashedAtMs == null && item.isTemplate
                LibraryView.PROJECTS -> item.trashedAtMs == null && !item.isTemplate && (folder == null || item.folder == folder)
            } && matches(item.name, query)
        }
        if (view == LibraryView.TRASH) {
            return listOfNotNull(shown.sortedByDescending { it.trashedAtMs }.takeIf { it.isNotEmpty() }?.let { LibraryGroup(null, it) })
        }
        val sorted = when (sort) {
            LibrarySort.EDITED -> shown.sortedByDescending { it.editedAtMs }
            LibrarySort.CREATED -> shown.sortedByDescending { it.createdAtMs }
            LibrarySort.NAME -> shown.sortedWith(compareBy<LibraryItem> { normalize(it.name) }.thenBy { it.name })
            LibrarySort.DURATION -> shown.sortedByDescending { it.durationUs }
        }
        if (sorted.isEmpty()) return emptyList()
        if (view != LibraryView.PROJECTS || sort != LibrarySort.EDITED) return listOf(LibraryGroup(null, sorted))
        return sorted.groupBy { section(it.editedAtMs, nowMs, zone) }
            .toSortedMap()
            .map { (section, list) -> LibraryGroup(section, list) }
    }

    fun section(atMs: Long, nowMs: Long, zone: ZoneId): LibrarySection {
        val day = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            !day.isBefore(today) -> LibrarySection.TODAY
            !day.isBefore(today.minusDays(30)) -> LibrarySection.PAST_30_DAYS
            else -> LibrarySection.OLDER
        }
    }

    /** User folders in use (not trashed), Default excluded, in name order. */
    fun folders(items: List<LibraryItem>): List<String> =
        items.asSequence().filter { it.trashedAtMs == null && it.folder != DEFAULT_FOLDER }
            .map { it.folder }.distinct().sortedBy(::normalize).toList()

    /** Case-, accent- and tashkeel-insensitive search; alef/ya/ta-marbuta forms and Arabic-Indic digits match too. */
    fun matches(name: String, query: String): Boolean {
        val q = normalize(query.trim())
        return q.isEmpty() || normalize(name).contains(q)
    }

    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (c in decomposed) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt() || c == 'ـ') continue
            out.append(
                when (c) {
                    'ٱ' -> 'ا' // alef wasla -> alef (hamza/madda forms decompose to alef + mark)
                    'ى' -> 'ي' // alef maqsura -> ya
                    'ة' -> 'ه' // ta marbuta -> ha
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    else -> c
                },
            )
        }
        return out.toString().lowercase(Locale.ROOT)
    }

    /** Thumbnail badge: 0:56, 2:25, 1:02:03. */
    fun durationBadge(durationUs: Long): String {
        val total = (durationUs.coerceAtLeast(0) + 500_000) / 1_000_000
        val h = total / 3600
        val m = total / 60 % 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
    }

    /** Today: time of day. This year: "Dec 3". Earlier: "2025-11-23". */
    fun dateLabel(atMs: Long, nowMs: Long, zone: ZoneId, locale: Locale): String {
        val at = Instant.ofEpochMilli(atMs).atZone(zone)
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val pattern = when {
            at.toLocalDate() == now.toLocalDate() -> "HH:mm"
            at.year == now.year -> "MMM d"
            else -> "yyyy-MM-dd"
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(at)
    }

    /**
     * The picture for an automatic cover: the first visual clip of the main track (else of any layer), a moment
     * in (up to 1 s, at most a third of the clip) so it skips fade-ins and black first frames. Null: no picture.
     */
    fun coverPoint(doc: ProjectDocument): CoverPoint? {
        val visual = setOf(MediaKind.VIDEO, MediaKind.IMAGE)
        val candidates = listOf(TrackKind.VIDEO, TrackKind.OVERLAY).asSequence().mapNotNull { kind ->
            doc.timeline.tracks.filter { it.kind == kind && !it.muted }
                .flatMap { it.clips }
                .filter { doc.mediaById(it.mediaId)?.kind in visual }
                .minByOrNull { it.startUs }
        }
        val clip = candidates.firstOrNull() ?: return null
        val media = doc.mediaById(clip.mediaId) ?: return null
        val into = if (media.kind == MediaKind.IMAGE) 0 else minOf(1_000_000, (clip.sourceEndUs - clip.sourceStartUs) / 3)
        return CoverPoint(media, clip.sourceStartUs + into)
    }

    data class CoverPoint(val media: MediaRef, val sourceUs: Long)
}
