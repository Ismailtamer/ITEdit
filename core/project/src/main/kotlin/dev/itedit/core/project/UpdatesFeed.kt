package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The Home "updates" bell: new releases of ITEdit and of the projects it builds on (GitHub), plus a curated list of
 * suggestions (tools, models, plugins, styles, fonts) kept in `catalog/updates.json` on the main branch.
 */
@Serializable
data class UpdateItem(
    val id: String,
    val title: String,
    val body: String = "",
    /** [KIND_RELEASE], [KIND_DEPENDENCY] or [KIND_SUGGESTION]. */
    val kind: String = KIND_SUGGESTION,
    /** ISO-8601 timestamp or date; ISO text sorts in time order. */
    val date: String = "",
    val url: String = "",
) {
    companion object {
        const val KIND_RELEASE = "release"
        const val KIND_DEPENDENCY = "dependency"
        const val KIND_SUGGESTION = "suggestion"
    }
}

object UpdatesFeed {
    const val CURATED_URL = "https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/updates.json"
    const val OWN_REPO = "ismailtamer/itedit"

    /** Projects ITEdit builds on; their newest release shows up as a "dependency" update. */
    val WATCHED = listOf(
        "androidx/media", "ggml-org/whisper.cpp", "k2-fsa/sherpa-onnx", "google-ai-edge/LiteRT-LM", "google-ai-edge/mediapipe",
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    private data class Curated(val items: List<UpdateItem> = emptyList())

    @Serializable
    private data class Release(
        val name: String? = null,
        val tag_name: String = "",
        val body: String? = null,
        val html_url: String = "",
        val published_at: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
    )

    /** Curated list; only https links are kept. */
    fun parseCurated(text: String): List<UpdateItem> =
        json.decodeFromString(Curated.serializer(), text).items.filter { it.id.isNotBlank() && it.title.isNotBlank() }
            .map { if (it.url.startsWith("https://")) it else it.copy(url = "") }

    /** The newest [limit] published releases of [repo] from the GitHub `releases` API answer. */
    fun parseReleases(repo: String, text: String, limit: Int = 1): List<UpdateItem> {
        val own = repo.equals(OWN_REPO, ignoreCase = true)
        return json.decodeFromString(ListSerializer(Release.serializer()), text)
            .filter { !it.draft && !it.prerelease && it.tag_name.isNotBlank() && it.published_at != null }
            .sortedByDescending { it.published_at }
            .take(limit)
            .map {
                val name = it.name?.takeIf(String::isNotBlank) ?: it.tag_name
                UpdateItem(
                    id = "$repo#${it.tag_name}",
                    title = if (own) "ITEdit ${it.tag_name}" else "${repo.substringAfter('/')} $name".trim(),
                    body = it.body.orEmpty().trim().replace(Regex("\\s+"), " ").take(240),
                    kind = if (own) UpdateItem.KIND_RELEASE else UpdateItem.KIND_DEPENDENCY,
                    date = it.published_at.orEmpty(),
                    url = it.html_url.takeIf { u -> u.startsWith("https://") }.orEmpty(),
                )
            }
    }

    /** Newest first, one entry per id. */
    fun merge(vararg lists: List<UpdateItem>): List<UpdateItem> =
        lists.toList().flatten().distinctBy { it.id }.sortedByDescending { stamp(it.date) }

    /** Items newer than [seen] (the newest date the user has already looked at; empty = never opened). */
    fun unread(items: List<UpdateItem>, seen: String): Int = items.count { stamp(it.date) > seen }

    /** Newest item time, in the form [unread] compares (store this as "seen"). */
    fun newest(items: List<UpdateItem>): String = items.maxOfOrNull { stamp(it.date) }.orEmpty()

    /** A date-only value counts as the end of that day, so a same-day suggestion is newer than a release seen that morning. */
    private fun stamp(date: String) = if (date.length == 10) date + "T23:59:59Z" else date

    fun encode(items: List<UpdateItem>): String = json.encodeToString(ListSerializer(UpdateItem.serializer()), items)

    fun decode(text: String): List<UpdateItem> = json.decodeFromString(ListSerializer(UpdateItem.serializer()), text)
}
