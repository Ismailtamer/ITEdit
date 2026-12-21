package dev.itedit.core.project.font

import java.net.URI

/** A font file (or a .zip of fonts) found on a web page. [family] is the CSS name when the page declared one. */
data class WebFont(val family: String, val url: String, val isZip: Boolean = false)

/** Finds downloadable font files in a page's HTML and CSS: `@font-face` rules and direct links. Pure, no network. */
object WebFontScan {

    private val EXT = Regex("""\.(ttf|otf|woff2?|ttc)(?=$|[?#])""", RegexOption.IGNORE_CASE)
    private val ZIP = Regex("""\.zip(?=$|[?#])""", RegexOption.IGNORE_CASE)
    private val FACE = Regex("""@font-face\s*\{([^}]*)}""", RegexOption.IGNORE_CASE)
    private val FAMILY = Regex("""font-family\s*:\s*(["']?)([^;"'}]+)\1""", RegexOption.IGNORE_CASE)
    private val SRC_URL = Regex("""url\(\s*(["']?)([^)"']+)\1\s*\)""", RegexOption.IGNORE_CASE)
    private val HREF = Regex("""(?:href|src|data-src|data-href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val LINK_CSS = Regex("""<link[^>]+>""", RegexOption.IGNORE_CASE)

    /** Stylesheet URLs a page links to (`<link rel="stylesheet" href=...>`), resolved against [base]. */
    fun stylesheets(html: String, base: String): List<String> =
        LINK_CSS.findAll(html).map { it.value }
            .filter { it.contains("stylesheet", ignoreCase = true) || it.contains(".css", ignoreCase = true) }
            .mapNotNull { tag -> HREF.find(tag)?.groupValues?.get(1)?.let { resolve(base, it) } }
            .distinct().toList()

    /** Fonts declared in [css] or [html] (inline `<style>`, direct links), resolved against [base]. One entry per file URL. */
    fun fonts(text: String, base: String): List<WebFont> {
        val out = LinkedHashMap<String, WebFont>()
        for (face in FACE.findAll(text)) {
            val body = face.groupValues[1]
            val family = FAMILY.find(body)?.groupValues?.get(2)?.trim().orEmpty()
            // A src list names several formats of one face; keep the first plain-font URL (TTF/OTF first, then WOFF).
            val urls = SRC_URL.findAll(body).map { it.groupValues[2].trim() }.filter { EXT.containsMatchIn(it) }.toList()
            val pick = urls.firstOrNull { it.contains(".ttf", true) || it.contains(".otf", true) } ?: urls.firstOrNull() ?: continue
            resolve(base, pick)?.let { out.putIfAbsent(it, WebFont(family.ifBlank { nameOf(it) }, it)) }
        }
        for (m in HREF.findAll(text)) {
            val raw = m.groupValues[1]
            val isFont = EXT.containsMatchIn(raw)
            val isZip = ZIP.containsMatchIn(raw)
            if (!isFont && !isZip) continue
            resolve(base, raw)?.let { out.putIfAbsent(it, WebFont(nameOf(it), it, isZip)) }
        }
        return out.values.toList()
    }

    /** `https://x.com/a/My%20Font-Bold.woff2?v=3` -> `My Font-Bold`. */
    fun nameOf(url: String): String {
        val leaf = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        val decoded = runCatching { java.net.URLDecoder.decode(leaf, "UTF-8") }.getOrDefault(leaf)
        return decoded.substringBeforeLast('.').ifBlank { decoded }
    }

    /** Absolute http(s) URL for [ref] relative to [base]; null for data: URIs and anything unparsable. */
    fun resolve(base: String, ref: String): String? = runCatching {
        val r = ref.trim().replace("&amp;", "&")
        if (r.startsWith("data:", true)) return null
        val abs = URI(base).resolve(URI(r.replace(" ", "%20")))
        abs.toString().takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }.getOrNull()
}
