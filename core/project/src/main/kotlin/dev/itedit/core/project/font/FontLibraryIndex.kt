package dev.itedit.core.project.font

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where a font in the library came from. */
enum class FontSource(val label: String) { IMPORTED("Imported"), GOOGLE("Google Fonts"), OPEN_ARABIC("Free Arabic fonts"), WEB("From websites"), FOLDER("Assets folder") }

/** A font saved in ITEdit's own library (app storage). [file] is the file name inside the library folder. */
@Serializable
data class LibraryFont(
    val file: String,
    val family: String,
    val style: String,
    val script: FontScript? = null,
    val source: FontSource = FontSource.IMPORTED,
    val addedAtMs: Long = 0,
)

/** The library's `library.json`, plus naming rules for saved files. */
object FontLibraryIndex {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val serializer = ListSerializer(LibraryFont.serializer())

    fun encode(fonts: List<LibraryFont>): String = json.encodeToString(serializer, fonts)

    fun decode(text: String): List<LibraryFont> = runCatching { json.decodeFromString(serializer, text) }.getOrDefault(emptyList())

    /** `Cairo Bold` + cff=false → `Cairo-Bold.ttf`; keeps letters/digits of any script, avoids names already taken. */
    fun fileName(family: String, style: String, cff: Boolean, taken: Set<String>): String {
        val base = "$family-$style".replace(Regex("""[^\p{L}\p{N}-]+"""), "").ifBlank { "font" }.take(80)
        val ext = if (cff) "otf" else "ttf"
        var name = "$base.$ext"
        var n = 2
        while (name.lowercase() in taken.map { it.lowercase() }) name = "$base-${n++}.$ext"
        return name
    }

    /** Adds [added], replacing an existing entry with the same family and style. Returns the new list and replaced files. */
    fun merge(current: List<LibraryFont>, added: List<LibraryFont>): Pair<List<LibraryFont>, List<String>> {
        fun id(f: LibraryFont) = f.family.lowercase() to f.style.lowercase()
        val ids = added.map(::id).toSet()
        val (replaced, kept) = current.partition { id(it) in ids }
        return (kept + added).sortedWith(compareBy({ it.family.lowercase() }, { it.style.lowercase() })) to replaced.map { it.file }
    }
}
