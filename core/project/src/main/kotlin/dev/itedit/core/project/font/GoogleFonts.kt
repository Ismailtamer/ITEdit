package dev.itedit.core.project.font

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLEncoder

/** One family in the Google Fonts catalog. [weights] are the upright static weights (100..900). */
data class GoogleFamily(
    val family: String,
    val category: String,
    val script: FontScript,
    val subsets: List<String>,
    val weights: List<Int>,
    val italicWeights: List<Int>,
    val popularity: Int,
) {
    /** The weight to download: 400 if offered, else the closest upright weight, else the closest italic one. */
    val regular: Pair<Int, Boolean>
        get() = weights.minByOrNull { kotlin.math.abs(it - 400) }?.let { it to false }
            ?: (italicWeights.minByOrNull { kotlin.math.abs(it - 400) } ?: 400) to true
}

/**
 * Google Fonts without an API key: the catalog comes from the public metadata feed the fonts.google.com site uses,
 * files from the CSS2 API (which serves TrueType to non-browser clients). Pure logic only; Android does the HTTP.
 */
object GoogleFonts {

    const val CATALOG_URL = "https://fonts.google.com/metadata/fonts"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Parses the metadata feed (it starts with an anti-JSON-hijacking prefix such as `)]}'`). Most popular first. */
    fun parseCatalog(text: String): List<GoogleFamily> {
        val start = text.indexOf('{')
        require(start >= 0) { "Not a Google Fonts catalog" }
        val root = json.parseToJsonElement(text.substring(start)) as? JsonObject ?: error("Not a Google Fonts catalog")
        val list = root["familyMetadataList"] as? JsonArray ?: error("Google Fonts catalog has no families")
        return list.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val family = (o["family"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val subsets = (o["subsets"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val variants = (o["fonts"] as? JsonObject)?.keys.orEmpty()
            GoogleFamily(
                family = family,
                category = (o["category"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                script = FontScript.forGoogle((o["primaryScript"] as? JsonPrimitive)?.contentOrNull, subsets),
                subsets = subsets,
                weights = variants.mapNotNull { it.toIntOrNull() }.sorted(),
                italicWeights = variants.filter { it.endsWith("i") }.mapNotNull { it.dropLast(1).toIntOrNull() }.sorted(),
                popularity = (o["popularity"] as? JsonPrimitive)?.intOrNull ?: Int.MAX_VALUE,
            )
        }.sortedWith(compareBy({ if (it.popularity <= 0) Int.MAX_VALUE else it.popularity }, { it.family }))
    }

    /** CSS2 request for one face. With [text], Google returns a tiny font holding only those characters (previews). */
    fun cssUrl(family: GoogleFamily, text: String? = null): String {
        val (weight, italic) = family.regular
        val name = URLEncoder.encode(family.family, "UTF-8") // spaces become '+', which CSS2 expects
        val axis = when {
            italic -> ":ital,wght@1,$weight"
            weight != 400 || 400 !in family.weights -> ":wght@$weight"
            else -> ""
        }
        val subset = text?.let { "&text=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        return "https://fonts.googleapis.com/css2?family=$name$axis$subset"
    }

    /** First font URL in a CSS2 response. */
    fun fontUrl(css: String): String? = Regex("""url\((https://[^)\s]+)\)""").find(css)?.groupValues?.get(1)

    /** Text for a catalog preview: two words in the family's own script. */
    fun previewText(family: GoogleFamily): String = family.script.sample
}
