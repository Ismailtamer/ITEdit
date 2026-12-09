package dev.itedit.core.project

import dev.itedit.core.project.font.FontFiles
import dev.itedit.core.project.font.FontScript
import dev.itedit.core.project.font.FontSource

/**
 * A font the app can use. [key] is a `file:` URI for library fonts or a document URI for assets-folder fonts,
 * stable across rescans. [script] is null until the file has been read (assets-folder fonts are read lazily).
 */
data class FontEntry(
    val key: String,
    val fileName: String,
    val family: String,
    val style: String,
    val source: FontSource = FontSource.FOLDER,
    val script: FontScript? = null,
)

/** Pure indexing rules for the `fonts/` asset folder (P1-07). The Android side only lists files. */
object FontIndex {

    /** Style words that end a font file name, e.g. `Inter-BoldItalic.ttf`. Longest first so "SemiBold" wins. */
    private val STYLE_WORDS = listOf(
        "ExtraLight", "UltraLight", "SemiBold", "DemiBold", "ExtraBold", "UltraBold",
        "Regular", "Italic", "Oblique", "Medium", "Light", "Black", "Heavy", "Thin", "Bold", "Book",
    )

    fun isFont(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in FontFiles.EXTENSIONS

    /** Fonts only, sorted by family then style; files with the same name keep the first one seen. */
    fun build(files: List<Pair<String, String>>): List<FontEntry> =
        files.asSequence()
            .filter { (_, name) -> isFont(name) && !name.startsWith(".") }
            .distinctBy { (_, name) -> name.lowercase() }
            .map { (key, name) -> entry(key, name) }
            .sortedWith(compareBy({ it.family.lowercase() }, { styleRank(it.style) }, { it.style }))
            .toList()

    internal fun entry(key: String, fileName: String): FontEntry {
        val base = fileName.substringBeforeLast('.')
        val dash = base.lastIndexOf('-')
        val (familyPart, stylePart) = if (dash > 0) {
            base.substring(0, dash) to base.substring(dash + 1)
        } else {
            peelStyle(base)
        }
        val style = splitWords(stylePart).ifBlank { "Regular" }
        val family = splitWords(familyPart).ifBlank { base }
        return FontEntry(key, fileName, family, style)
    }

    /** `RobotoBold` → ("Roboto", "Bold"); `Lobster` → ("Lobster", ""). Repeats for `RobotoBoldItalic`. */
    private fun peelStyle(base: String): Pair<String, String> {
        var family = base.replace('_', ' ').trim()
        var style = ""
        while (true) {
            val word = STYLE_WORDS.firstOrNull { family.endsWith(it, ignoreCase = true) && family.length > it.length }
                ?: break
            style = family.takeLast(word.length) + style
            family = family.dropLast(word.length).trimEnd(' ', '_')
        }
        return family to style
    }

    /** `OpenSans_Condensed` → "Open Sans Condensed"; keeps all-caps runs like "PT" together. */
    private fun splitWords(text: String): String =
        text.replace('_', ' ')
            .replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun styleRank(style: String): Int = when (style.lowercase()) {
        "regular", "book" -> 0
        "italic" -> 1
        else -> 2
    }
}
