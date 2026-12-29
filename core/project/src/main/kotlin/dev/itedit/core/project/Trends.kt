package dev.itedit.core.project

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * A trending caption look found online (by the AI or in a GitHub repo's `itedit-styles.json`). It is data only: names
 * from the app's own word effects and text effects plus colours and numbers, so adopting one never runs downloaded code.
 * Colours are `#RRGGBB` or `#AARRGGBB`.
 */
@Serializable
data class TrendStyle(
    val id: String,
    val name: String,
    /** ISO 639-1 language the look suits ("ar", "en", "es"...). */
    val lang: String = "en",
    /** Where the trend comes from: "TikTok", "Instagram", "AI", "GitHub owner/repo"... */
    val source: String = "AI",
    val why: String = "",
    val wordFx: String = "NONE",
    val wordsOnScreen: Int = 0,
    val color: String = "#FFFFFF",
    val outline: String = "#000000",
    val outlineFraction: Float = 0.004f,
    val highlight: String? = null,
    val box: String? = null,
    val glow: String? = null,
    val gradient: String? = null,
    val shadow: Boolean = false,
    val uppercase: Boolean = false,
    val bold: Boolean = false,
    val sizeFraction: Float = 0.055f,
    /** Optional text effects, by [TextReveal], [TextCamera] and [TextSparkle] name. */
    val reveal: String? = null,
    val camera: String? = null,
    val sparkle: String? = null,
    /** "trend" (what is popular now), "creative" (out-of-the-box, inventive) or "arabic" (Arabic-text specific, always lang ar). */
    val group: String = "trend",
    /** Optional 3D look and kinetic motion, by the names in [Depth3D.PRESETS] and [KineticFx.PRESETS]. */
    val depth: String? = null,
    val kinetic: String? = null,
    /** Found by a live web search (true) or written from the AI's memory / a repo (false). Set by the app, not trusted from the reply. */
    val live: Boolean = false,
)

object Trends {
    const val MANIFEST = "itedit-styles.json"
    const val ARABIC_SHARE = 0.5f
    /** Source label of the bundled looks adapted from explainer-video; they are a fixed catalog, so [balance] leaves them out of the Arabic count. */
    const val EXPLAINER_SOURCE = "Explainer styles (MIT)"

    val LANGUAGES = listOf("ar" to "Arabic", "en" to "English", "es" to "Spanish", "fr" to "French", "tr" to "Turkish", "hi" to "Hindi", "id" to "Indonesian", "pt" to "Portuguese", "ru" to "Russian", "ur" to "Urdu")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    fun languageName(code: String) = LANGUAGES.firstOrNull { it.first == code }?.second ?: code.uppercase()

    /** The AI request: ~half Arabic, only values the app can draw. */
    val GROUPS = listOf("arabic" to "Arabic text", "creative" to "Out of the box", "trend" to "Trending")

    fun prompt(count: Int, platforms: List<String>, live: Boolean = false): Pair<String, String> {
        val system = "You are a short-form video trend scout for a caption editor. Reply with a JSON array only, no prose."
        val fx = WordFx.entries.filter { it != WordFx.NONE }.joinToString(",") { it.name }
        val depth = Depth3D.PRESETS.joinToString(",") { it.first }
        val kinetic = KineticFx.PRESETS.joinToString(",") { it.first }
        val a = count * 2 / 5; val c = count / 4; val t = count - a - c
        val prompt = """${if (live) "Search the web for what is trending right now (this month). " else ""}List $count caption/text styles for: ${platforms.joinToString(", ")}, in three groups (key "group"):
- "arabic" ($a items, lang "ar"): styles made for Arabic TEXT: calligraphy-inspired looks (naskh, thuluth, diwani, kufi, ruq'ah colour and glow schemes), Ramadan/Eid, Quran and nasheed captions, khutba/dawah, Khaleeji/Egyptian/Levant/Maghrebi social-media styles, Arabic song lyrics, poetry (shi'r) and quote cards.
- "creative" ($c items): out-of-the-box, inventive, unusual combinations that are not the usual yellow-highlight look (neon signs, glitch, ink/paper, chrome, hologram, gradient fire, handwritten), any language.
- "trend" ($t items): the most popular styles now; at least half lang "ar", the rest over en, es, fr, tr, hi, id, pt, ru, ur.
Only describe looks you really know; do not invent names. Each item is an object with keys:
id (short lowercase slug), name, lang, group, source (the platform or scene), why (one short sentence),
wordFx (one of NONE,$fx), wordsOnScreen (0-5), color, outline, outlineFraction (0-0.02), highlight, box, glow, gradient
(colours as #RRGGBB, or null), shadow, uppercase, bold (true/false), sizeFraction (0.04-0.12),
reveal (NONE|TRACE|BLUEPRINT), camera (NONE|PUSH_IN|PULL_OUT), sparkle (NONE|SHIMMER|PULSE|EMERGE|SCAN|BLOOM|EDGE),
depth (null or one of $depth), kinetic (null or one of $kinetic).
Keep Arabic text joined: never suggest letter-by-letter effects or letter spacing for lang "ar"."""
        return system to prompt
    }

    /** Styles from an AI reply or a manifest: a JSON array, an object with `styles`, or one object; fences are ignored. */
    fun parse(text: String, defaultSource: String? = null): List<TrendStyle> {
        val body = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = listOf(body.indexOf('['), body.indexOf('{')).filter { it >= 0 }.minOrNull() ?: return emptyList()
        val slice = body.substring(start)
        val list = runCatching { json.decodeFromString(ListSerializer(TrendStyle.serializer()), slice.substring(0, slice.lastIndexOf(']') + 1)) }
            .recoverCatching { listOf(json.decodeFromString(TrendStyle.serializer(), slice.substring(0, slice.lastIndexOf('}') + 1))) }
            .recoverCatching { json.decodeFromString(Wrapper.serializer(), slice.substring(0, slice.lastIndexOf('}') + 1)).styles }
            .getOrDefault(emptyList())
        return list.mapNotNull { clean(it, defaultSource) }.distinctBy { it.id }
    }

    @Serializable
    private class Wrapper(val styles: List<TrendStyle> = emptyList())

    private fun clean(t: TrendStyle, defaultSource: String?): TrendStyle? {
        val id = t.id.lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').take(40)
        if (id.isEmpty() || t.name.isBlank()) return null
        val group = t.group.lowercase().takeIf { g -> GROUPS.any { it.first == g } } ?: "trend"
        return t.copy(
            id = id, name = t.name.trim().take(40), group = group,
            lang = if (group == "arabic") "ar" else t.lang.lowercase().take(3).ifBlank { "en" },
            source = (defaultSource ?: t.source.takeIf { it != EXPLAINER_SOURCE } ?: "AI").trim().take(60).ifBlank { "AI" }, why = t.why.trim().take(160),
            wordsOnScreen = t.wordsOnScreen.coerceIn(0, 5), outlineFraction = t.outlineFraction.coerceIn(0f, 0.02f),
            sizeFraction = t.sizeFraction.coerceIn(0.03f, 0.14f), live = false,
        )
    }

    /**
     * Keeps Arabic at [share] of the list (default half): when other languages would outnumber it, the extras are
     * dropped. Never invents Arabic styles, so the result may be shorter.
     */
    fun balance(styles: List<TrendStyle>, share: Float = ARABIC_SHARE): List<TrendStyle> {
        val fixed = styles.filter { it.source == EXPLAINER_SOURCE }
        val arabic = styles.filter { it.lang == "ar" && it !in fixed }
        val others = styles.filter { it.lang != "ar" && it !in fixed }
        val maxOthers = (arabic.size * (1 - share) / share).toInt()
        return arabic + others.take(if (arabic.isEmpty()) others.size else maxOthers) + fixed
    }

    /** The look on top of [current], keeping its font, position, speaker setting and type styling like a library preset. */
    fun apply(current: SubtitleStyle, t: TrendStyle): SubtitleStyle {
        val arabic = t.lang == "ar"
        val kineticFx = KineticFx.PRESETS.firstOrNull { it.first.equals(t.kinetic?.trim(), true) }?.second
            // Arabic letters must stay joined, so a per-letter motion is dropped for Arabic.
            ?.takeIf { !(arabic && it.unit == KineticUnit.LETTER) }
        val fx = TextFx(
            kinetic = kineticFx ?: KineticFx(),
            depth = Depth3D.PRESETS.firstOrNull { it.first.equals(t.depth?.trim(), true) }?.second ?: Depth3D(),
            reveal = enumOf<TextReveal>(t.reveal) ?: TextReveal.NONE,
            camera = enumOf<TextCamera>(t.camera) ?: TextCamera.NONE,
            sparkle = enumOf<TextSparkle>(t.sparkle)?.takeIf { !it.legacy } ?: TextSparkle.NONE,
        )
        val color = colour(t.color) ?: 0xFFFFFFFF.toInt()
        val preset = CaptionPresets.Preset(
            "trend:${t.id}", t.name, CaptionPresets.NONE.style.copy(
                wordFx = enumOf<WordFx>(t.wordFx) ?: WordFx.NONE, wordsOnScreen = t.wordsOnScreen,
                color = color, outlineColor = colour(t.outline) ?: 0xFF000000.toInt(), outlineFraction = t.outlineFraction,
                highlightColor = colour(t.highlight) ?: 0xFFFFE14D.toInt(), boxColor = colour(t.box), glowColor = colour(t.glow),
                gradientColor = colour(t.gradient), shadow = t.shadow, uppercase = t.uppercase, sizeFraction = t.sizeFraction,
                bold = t.bold, presetId = "trend:${t.id}",
            ), CaptionPresets.Category.TRENDING,
        )
        val applied = CaptionPresets.apply(current, preset)
        return applied.copy(bold = t.bold, fx = (current.fx?.copy(reveal = fx.reveal, camera = fx.camera, sparkle = fx.sparkle, kinetic = fx.kinetic, depth = fx.depth) ?: fx).takeIf { it.isOn }, presetId = preset.id)
    }

    fun markLive(styles: List<TrendStyle>): List<TrendStyle> = styles.map { it.copy(live = true) }

    fun encode(styles: List<TrendStyle>): String = json.encodeToString(ListSerializer(TrendStyle.serializer()), styles)

    private inline fun <reified E : Enum<E>> enumOf(name: String?): E? = name?.let { n -> enumValues<E>().firstOrNull { it.name.equals(n.trim(), true) } }

    internal fun colour(hex: String?): Int? {
        val h = hex?.trim()?.removePrefix("#") ?: return null
        if (!h.matches(Regex("[0-9a-fA-F]{6}|[0-9a-fA-F]{8}"))) return null
        val v = h.toLong(16).toInt()
        return if (h.length == 6) v or 0xFF000000.toInt() else v
    }
}
