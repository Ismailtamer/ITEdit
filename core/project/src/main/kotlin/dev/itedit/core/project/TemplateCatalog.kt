package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Online catalog of open-source project templates for the home screen. Each entry is a portable
 * [ProjectArchive] (`.itedit.zip`) under an open licence; the app lists them, sorted and searched here, downloads
 * one on demand and imports it as a new project. Anyone can add a template by a pull request to `catalog/templates`.
 */
@Serializable
data class TemplateCatalog(
    val version: Int = 1,
    val updated: String = "",
    val templates: List<Entry> = emptyList(),
) {
    @Serializable
    data class Entry(
        val id: String,
        val name: String,
        val author: String,
        val license: String,
        /** Project home page, shown in the credits. */
        val home: String = "",
        /** Download URL of the `.itedit.zip`, absolute. */
        val url: String,
        /** Absolute URL of a still showing what the template looks like, or empty. */
        val thumb: String = "",
        val tags: List<String> = emptyList(),
        /** Likes or downloads; higher is more popular. Kept up to date in the catalog file. */
        val popularity: Int = 0,
        /** ISO date (yyyy-MM-dd) it was added; ISO dates sort as text. */
        val added: String = "",
        val bytes: Long = 0,
    ) {
        /** Credits line, e.g. "Creator starter by ITEdit (CC0-1.0)". */
        val credit: String get() = "$name by $author ($license)"
    }

    enum class Sort { POPULAR, NEWEST, OLDEST, NAME }

    /** Entries under an open licence matching [query] (name, tags, author; accents and case ignored), in [sort] order. */
    fun arrange(query: String, sort: Sort): List<Entry> {
        val q = ProjectLibrary.normalize(query.trim())
        val shown = templates.filter { isOpen(it.license) && it.url.startsWith("https://") }.filter { e ->
            q.isEmpty() || (listOf(e.name, e.author) + e.tags).any { ProjectLibrary.normalize(it).contains(q) }
        }
        val byName = compareBy<Entry> { ProjectLibrary.normalize(it.name) }
        return when (sort) {
            Sort.POPULAR -> shown.sortedWith(compareByDescending<Entry> { it.popularity }.then(byName))
            Sort.NEWEST -> shown.sortedWith(compareByDescending<Entry> { it.added }.then(byName))
            Sort.OLDEST -> shown.sortedWith(compareBy<Entry> { it.added }.then(byName))
            Sort.NAME -> shown.sortedWith(byName)
        }
    }

    /** [online] wins: same-id entries are replaced, others are kept. */
    fun mergedWith(online: TemplateCatalog) = TemplateCatalog(
        version = maxOf(version, online.version),
        updated = online.updated.ifEmpty { updated },
        templates = (online.templates + templates).distinctBy { it.id },
    )

    companion object {
        /** Published from `catalog/templates` on the main branch. */
        const val URL = "https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/templates/templates.json"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false }

        fun parse(text: String): TemplateCatalog = json.decodeFromString(serializer(), text)

        fun encode(catalog: TemplateCatalog): String = json.encodeToString(serializer(), catalog)

        /** Free-to-reuse licences only; anything non-commercial or no-derivatives is never listed. */
        fun isOpen(license: String): Boolean {
            val l = license.trim().uppercase()
            if (l.contains("-NC") || l.contains("-ND") || l.contains(" NC") || l.contains(" ND")) return false
            return OPEN.any { l.startsWith(it) }
        }

        private val OPEN = listOf("CC0", "CC-BY", "CC BY", "MIT", "APACHE", "BSD", "UNLICENSE", "OFL", "ISC")
    }
}
