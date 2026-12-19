package dev.itedit.core.project.font

/** One free font served as a plain TTF from a public GitHub repo (no login, no API key). */
data class OpenFont(val family: String, val url: String, val script: FontScript, val license: String, val origin: String, val note: String)

/**
 * Curated free Arabic-script fonts that are not (only) on Google Fonts. Every entry was checked to be a direct
 * `raw.githubusercontent.com` download with an open license (OFL, or Apache/public domain for Roboto-based ones).
 */
object OpenArabicFonts {

    private const val RAW = "https://raw.githubusercontent.com/"
    private const val NOTO = RAW + "notofonts/notofonts.github.io/main/fonts/"

    private fun r(repo: String, file: String) = RAW + "rastikerdar/$repo/master/dist/$file.ttf"

    val all: List<OpenFont> = listOf(
        OpenFont("Vazirmatn", RAW + "rastikerdar/vazirmatn/master/fonts/ttf/Vazirmatn-Regular.ttf", FontScript.ARABIC, "OFL", "rastikerdar", "Clean UI sans, Arabic and Persian"),
        OpenFont("Estedad", RAW + "aminabedi68/Estedad/master/fonts/ttf/Estedad-Regular.ttf", FontScript.ARABIC, "OFL", "aminabedi68", "Modern sans, great for titles"),
        OpenFont("Shabnam", r("shabnam-font", "Shabnam"), FontScript.ARABIC, "OFL", "rastikerdar", "Friendly sans"),
        OpenFont("Sahel", r("sahel-font", "Sahel"), FontScript.ARABIC, "OFL", "rastikerdar", "Rounded sans"),
        OpenFont("Samim", r("samim-font", "Samim"), FontScript.ARABIC, "OFL", "rastikerdar", "Neutral sans"),
        OpenFont("Tanha", r("tanha-font", "Tanha"), FontScript.ARABIC, "Public domain / Apache", "rastikerdar", "Light, elegant sans"),
        OpenFont("Nahid", r("nahid-font", "Nahid"), FontScript.ARABIC, "Public domain / Apache", "rastikerdar", "Soft sans"),
        OpenFont("Parastoo", r("parastoo-font", "Parastoo"), FontScript.ARABIC, "OFL", "rastikerdar", "Naskh-style text serif"),
        OpenFont("Gandom", r("gandom-font", "Gandom"), FontScript.ARABIC, "OFL", "rastikerdar", "Serif for subtitles"),
        OpenFont("Noto Kufi Arabic", NOTO + "NotoKufiArabic/full/ttf/NotoKufiArabic-Regular.ttf", FontScript.ARABIC, "OFL", "Noto (official repo)", "Kufi, bold geometric look"),
        OpenFont("Noto Naskh Arabic", NOTO + "NotoNaskhArabic/full/ttf/NotoNaskhArabic-Regular.ttf", FontScript.ARABIC, "OFL", "Noto (official repo)", "Traditional Naskh"),
        OpenFont("Noto Nastaliq Urdu", NOTO + "NotoNastaliqUrdu/full/ttf/NotoNastaliqUrdu-Regular.ttf", FontScript.ARABIC, "OFL", "Noto (official repo)", "Nastaliq calligraphy for Urdu and Persian"),
    )
}
