package dev.itedit.feature.editor

import dev.itedit.core.project.TrendStyle
import dev.itedit.core.project.Trends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Trend sources that need no key: GitHub repos tagged `itedit-styles` (their `itedit-styles.json` is read as data) and
 * other style or plugin repos that are only listed with a link, since their code is never run. Network only on tap.
 */
internal object TrendFinder {

    class Repo(val fullName: String, val description: String, val stars: Int, val url: String)

    class Found(val styles: List<TrendStyle>, val tools: List<Repo>)

    suspend fun github(): Found = withContext(Dispatchers.IO) {
        val styles = mutableListOf<TrendStyle>()
        val tagged = search("topic:itedit-styles")
        for (r in tagged.take(10)) {
            val branch = r.second
            val text = runCatching { get("https://raw.githubusercontent.com/${r.first.fullName}/$branch/${Trends.MANIFEST}") }.getOrNull() ?: continue
            styles += Trends.parse(text, "GitHub ${r.first.fullName}")
        }
        // Bundled catalog: caption looks adapted from the MIT-licensed doorlessai/explainer-video palettes (catalog/EXPLAINER-NOTICE.txt).
        runCatching { get("https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/explainer-styles.json") }.getOrNull()
            ?.let { styles += Trends.parse(it, Trends.EXPLAINER_SOURCE) }
        val tools = (search("caption preset OR subtitle style OR autocut premiere in:name,description") + search("capcut caption template in:name,description"))
            .map { it.first }.filter { t -> tagged.none { it.first.fullName == t.fullName } }.distinctBy { it.fullName }.take(12)
        Found(styles, tools)
    }

    private fun search(q: String): List<Pair<Repo, String>> {
        val url = "https://api.github.com/search/repositories?sort=updated&per_page=10&q=" + java.net.URLEncoder.encode(q, "UTF-8")
        val items = JSONObject(get(url) ?: return emptyList()).optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map { items.getJSONObject(it) }
            .filter { Trends.repoLooksSafe(it.optString("name"), it.optString("description", "")) }.map { o ->
            Repo(o.getString("full_name"), o.optString("description", "").take(140), o.optInt("stargazers_count"), o.getString("html_url")) to
                o.optString("default_branch", "main")
        }
    }

    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "ITEdit")
            conn.setRequestProperty("Accept", "application/json, text/plain")
            val code = conn.responseCode
            if (code == 404) return null
            if (code == 403 || code == 429) error("GitHub asks to wait a minute before searching again")
            if (code !in 200..299) error("GitHub answered HTTP $code. Try again later.")
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size > 512 * 1024) error("A trend file was too big")
            return bytes.decodeToString()
        } finally {
            conn.disconnect()
        }
    }
}
