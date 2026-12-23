package dev.itedit.core.project

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Online element and text-template catalog (P3-06e). A JSON file listing stickers, animated emoji, icons and shapes
 * from freely licensed open-source sets, plus text templates (English and Arabic). The app ships a curated copy,
 * fetches the full one (rebuilt weekly by CI from the upstream sets) and keeps it for offline use. Pictures are
 * downloaded on first use and cached; a sticker is then a title clip with [TitleStyle.sticker] set.
 */
@Serializable
data class ElementCatalog(
    val version: Int = 1,
    /** When CI built this file (ISO date); informational. */
    val updated: String = "",
    val sources: List<Source> = emptyList(),
    val sections: List<Section> = emptyList(),
    val elements: List<Item> = emptyList(),
    val templates: List<Template> = emptyList(),
) {
    /** One open-source set: where its files live and how it must be credited. */
    @Serializable
    data class Source(
        val id: String,
        val name: String,
        val author: String,
        val license: String,
        /** Project home page, shown in the credits. */
        val home: String = "",
        /** Prefix of every file URL in this set. */
        val base: String,
        /** One-colour icons: drawn in the layer's color. */
        val tint: Boolean = false,
    ) {
        /** Credits line, e.g. "Fluent Emoji by Microsoft (MIT)". */
        val credit: String get() = "$name by $author ($license)"
    }

    @Serializable
    data class Section(
        val id: String,
        val name: String,
        @SerialName("nameAr") val nameAr: String = "",
        /** Templates rather than pictures. */
        val templates: Boolean = false,
    )

    /** A picture. Short field names keep the weekly file (thousands of items) small. */
    @Serializable
    data class Item(
        /** Source id. */
        val s: String,
        /** Path under the source's [Source.base]. */
        val p: String,
        /** Display name. */
        val n: String,
        /** Section ids it is listed in. */
        val sec: List<String>,
        /** Search words (any language). */
        val t: List<String> = emptyList(),
        /** Width / height. */
        val a: Float = 1f,
    ) {
        val key: String get() = "$s/$p"
    }

    /** A ready-made text title. [font] is a Google Fonts family, downloaded the first time the template is used. */
    @Serializable
    data class Template(
        val id: String,
        val name: String,
        val sec: String,
        val font: String? = null,
        val style: TitleStyle,
    )

    fun source(id: String): Source? = sources.firstOrNull { it.id == id }

    fun items(section: String): List<Item> = elements.filter { section in it.sec }

    fun templates(section: String): List<Template> = templates.filter { it.sec == section }

    /** Full download URL of a sticker key, or null if its source is unknown. */
    fun url(key: String): String? {
        val slash = key.indexOf('/')
        if (slash <= 0) return null
        return source(key.substring(0, slash))?.let { it.base + key.substring(slash + 1) }
    }

    /** Pictures whose name or tags contain [query] (case, accent, tashkeel and alef/ya forms ignored). */
    fun search(query: String, limit: Int = 300): List<Item> {
        val q = ProjectLibrary.normalize(query.trim())
        if (q.isEmpty()) return emptyList()
        return elements.asSequence()
            .filter { e -> ProjectLibrary.normalize(e.n).contains(q) || e.t.any { ProjectLibrary.normalize(it).contains(q) } }
            .take(limit).toList()
    }

    /** The look a picked sticker lands with: a quarter of the frame tall, popping in. */
    fun stickerStyle(item: Item): TitleStyle = TitleStyle(
        text = "", sticker = item.key, stickerTint = source(item.s)?.tint == true, logoAspect = item.a,
        sizeFraction = 0.25f, shadow = false, animIn = TitleAnim.POP, animOut = TitleAnim.FADE,
    )

    /** Credits for the sources this catalog lists. */
    val credits: List<String> get() = sources.map { it.credit }

    /** [online] wins: its sources, sections and templates replace same-id ones here; pictures are merged by key. */
    fun mergedWith(online: ElementCatalog): ElementCatalog = ElementCatalog(
        version = maxOf(version, online.version),
        updated = online.updated.ifEmpty { updated },
        sources = (online.sources + sources).distinctBy { it.id },
        sections = (online.sections + sections).distinctBy { it.id },
        elements = (online.elements + elements).distinctBy { it.key },
        templates = (online.templates + templates).distinctBy { it.id },
    )

    companion object {
        const val VERSION = 1
        const val ARABIC = "arabic"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false }

        fun parse(text: String): ElementCatalog = json.decodeFromString(serializer(), text)

        fun encode(catalog: ElementCatalog): String = json.encodeToString(serializer(), catalog)

        /** Lottie animations are stored as JSON, animated GIFs as GIF; everything else as a still picture. */
        fun isAnimated(key: String): Boolean = key.endsWith(".json", ignoreCase = true) || isGif(key)

        fun isGif(key: String): Boolean = key.endsWith(".gif", ignoreCase = true)

        /** Cache file name for a key. SVGs are rasterised on download, so they are kept as PNG. */
        fun fileName(key: String): String {
            val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            val ext = key.substringAfterLast('.', "").lowercase()
            return hash + "." + when (ext) { "json" -> "json"; "gif" -> "gif"; "webp" -> "webp"; "jpg", "jpeg" -> "jpg"; else -> "png" }
        }

        /**
         * Why an Arabic (or any right-to-left) template would break Arabic text, empty when fine. Arabic letters join,
         * so letter spacing, forced case and typewriter reveals (which cut words mid-letter) are not allowed, and a
         * font that has Arabic letters must be named (the default bold sans is Latin-first on many phones).
         */
        fun arabicProblems(t: Template): List<String> = buildList {
            val s = t.style
            if (!hasArabic(s.text) && s.blocks.none { hasArabic(it.text) }) add("no Arabic text")
            if (s.letterSpacing != 0f) add("letter spacing breaks joined letters")
            if (s.uppercase) add("uppercase does not apply to Arabic")
            if (s.animIn == TitleAnim.TYPEWRITER || s.animOut == TitleAnim.TYPEWRITER) add("typewriter splits words")
            if (t.font.isNullOrBlank()) add("needs an Arabic font")
        }

        fun hasArabic(text: String): Boolean = text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
    }
}
