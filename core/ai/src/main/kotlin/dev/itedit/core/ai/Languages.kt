package dev.itedit.core.ai

/**
 * One language or dialect the translator can target or read. [code] is a BCP-47 tag; a dialect's [base] is its
 * language ("ar"), which is what on-device engines without dialects (Google ML Kit) use. [prompt] is how AI engines
 * are told the language, so dialects come out as spoken there rather than in the standard form.
 */
data class Language(val code: String, val name: String, val native: String, val prompt: String = name) {
    val base: String get() = code.substringBefore('-')
    val dialect: Boolean get() = code.startsWith("ar-")
    val arabic: Boolean get() = base == "ar"
}

/** Languages offered for caption translation (source and target), with Arabic dialects listed next to Arabic. */
object Languages {

    private fun dialect(code: String, name: String, native: String, region: String) = Language(
        code, name, native,
        "$name (colloquial $region dialect as people there speak and write it, in Arabic script; not Modern Standard Arabic)",
    )

    /** Arabic and its dialects, in the order shown. */
    val ARABIC: List<Language> = listOf(
        Language("ar", "Arabic (Modern Standard)", "العربية الفصحى", "Modern Standard Arabic"),
        dialect("ar-EG", "Egyptian Arabic", "المصرية", "Egyptian"),
        dialect("ar-SA", "Saudi Arabic", "السعودية", "Saudi (Najdi and Hijazi)"),
        dialect("ar-AE", "Emirati Arabic", "الإماراتية", "Emirati"),
        dialect("ar-KW", "Kuwaiti Arabic", "الكويتية", "Kuwaiti"),
        dialect("ar-QA", "Qatari / Bahraini Arabic", "القطرية والبحرينية", "Qatari and Bahraini Gulf"),
        dialect("ar-OM", "Omani Arabic", "العمانية", "Omani"),
        dialect("ar-YE", "Yemeni Arabic", "اليمنية", "Yemeni"),
        dialect("ar-IQ", "Iraqi Arabic", "العراقية", "Iraqi"),
        dialect("ar-SY", "Syrian Arabic", "السورية", "Syrian (Levantine)"),
        dialect("ar-LB", "Lebanese Arabic", "اللبنانية", "Lebanese (Levantine)"),
        dialect("ar-JO", "Jordanian Arabic", "الأردنية", "Jordanian (Levantine)"),
        dialect("ar-PS", "Palestinian Arabic", "الفلسطينية", "Palestinian (Levantine)"),
        dialect("ar-SD", "Sudanese Arabic", "السودانية", "Sudanese"),
        dialect("ar-LY", "Libyan Arabic", "الليبية", "Libyan"),
        dialect("ar-TN", "Tunisian Arabic", "التونسية", "Tunisian (Maghrebi)"),
        dialect("ar-DZ", "Algerian Arabic", "الجزائرية", "Algerian (Maghrebi)"),
        dialect("ar-MA", "Moroccan Arabic (Darija)", "الدارجة المغربية", "Moroccan Darija (Maghrebi)"),
        dialect("ar-MR", "Mauritanian Arabic (Hassaniya)", "الحسانية", "Mauritanian Hassaniya"),
    )

    // code|English name|native name
    private const val TABLE = """
af|Afrikaans|Afrikaans
sq|Albanian|Shqip
am|Amharic|አማርኛ
hy|Armenian|Հայերեն
as|Assamese|অসমীয়া
az|Azerbaijani|Azərbaycan
eu|Basque|Euskara
be|Belarusian|Беларуская
bn|Bengali|বাংলা
bs|Bosnian|Bosanski
bg|Bulgarian|Български
my|Burmese|မြန်မာ
ca|Catalan|Català
ceb|Cebuano|Cebuano
zh-Hans|Chinese (Simplified)|简体中文
zh-Hant|Chinese (Traditional)|繁體中文
yue|Cantonese|粵語
hr|Croatian|Hrvatski
cs|Czech|Čeština
da|Danish|Dansk
nl|Dutch|Nederlands
en|English|English
en-US|English (US)|English (US)
en-GB|English (UK)|English (UK)
eo|Esperanto|Esperanto
et|Estonian|Eesti
fil|Filipino (Tagalog)|Filipino
fi|Finnish|Suomi
fr|French|Français
fr-CA|French (Canada)|Français (Canada)
gl|Galician|Galego
ka|Georgian|ქართული
de|German|Deutsch
el|Greek|Ελληνικά
gu|Gujarati|ગુજરાતી
ht|Haitian Creole|Kreyòl ayisyen
ha|Hausa|Hausa
he|Hebrew|עברית
hi|Hindi|हिन्दी
hu|Hungarian|Magyar
is|Icelandic|Íslenska
ig|Igbo|Igbo
id|Indonesian|Bahasa Indonesia
ga|Irish|Gaeilge
it|Italian|Italiano
ja|Japanese|日本語
jv|Javanese|Basa Jawa
kn|Kannada|ಕನ್ನಡ
kk|Kazakh|Қазақ
km|Khmer|ខ្មែរ
rw|Kinyarwanda|Kinyarwanda
ko|Korean|한국어
ku|Kurdish (Kurmanji)|Kurmancî
ckb|Kurdish (Sorani)|کوردی
ky|Kyrgyz|Кыргызча
lo|Lao|ລາວ
la|Latin|Latina
lv|Latvian|Latviešu
lt|Lithuanian|Lietuvių
lb|Luxembourgish|Lëtzebuergesch
mk|Macedonian|Македонски
mg|Malagasy|Malagasy
ms|Malay|Bahasa Melayu
ml|Malayalam|മലയാളം
mt|Maltese|Malti
mi|Maori|Māori
mr|Marathi|मराठी
mn|Mongolian|Монгол
ne|Nepali|नेपाली
no|Norwegian|Norsk
or|Odia|ଓଡ଼ିଆ
ps|Pashto|پښتو
fa|Persian (Farsi)|فارسی
fa-AF|Dari|دری
pl|Polish|Polski
pt|Portuguese|Português
pt-BR|Portuguese (Brazil)|Português (Brasil)
pa|Punjabi|ਪੰਜਾਬੀ
ro|Romanian|Română
ru|Russian|Русский
sm|Samoan|Gagana Samoa
gd|Scottish Gaelic|Gàidhlig
sr|Serbian|Српски
st|Sesotho|Sesotho
sn|Shona|chiShona
sd|Sindhi|سنڌي
si|Sinhala|සිංහල
sk|Slovak|Slovenčina
sl|Slovenian|Slovenščina
so|Somali|Soomaali
es|Spanish|Español
es-419|Spanish (Latin America)|Español (Latinoamérica)
su|Sundanese|Basa Sunda
sw|Swahili|Kiswahili
sv|Swedish|Svenska
tg|Tajik|Тоҷикӣ
ta|Tamil|தமிழ்
tt|Tatar|Татар
te|Telugu|తెలుగు
th|Thai|ไทย
ti|Tigrinya|ትግርኛ
tr|Turkish|Türkçe
tk|Turkmen|Türkmen
uk|Ukrainian|Українська
ur|Urdu|اردو
ug|Uyghur|ئۇيغۇرچە
uz|Uzbek|Oʻzbek
vi|Vietnamese|Tiếng Việt
cy|Welsh|Cymraeg
xh|Xhosa|isiXhosa
yi|Yiddish|ייִדיש
yo|Yoruba|Yorùbá
zu|Zulu|isiZulu
"""

    /** Every language: Arabic and its dialects first, then the rest A to Z. */
    val ALL: List<Language> = ARABIC + TABLE.trim().lines().map { line ->
        val (code, name, native) = line.split('|')
        Language(code, name, native)
    }.sortedBy { it.name }

    /** Quick picks shown as chips. */
    val COMMON: List<Language> = listOf("en", "ar", "ar-EG", "ar-SA", "fr", "es").map { byCode(it)!! }

    fun byCode(code: String): Language? = ALL.firstOrNull { it.code.equals(code, ignoreCase = true) }

    /** The language whose code, English or native name is [text]; also "Arabic" and plain names typed by hand. */
    fun find(text: String): Language? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (t.equals("Arabic", ignoreCase = true)) return byCode("ar")
        return ALL.firstOrNull { it.code.equals(t, true) || it.name.equals(t, true) || it.native.equals(t, true) }
    }

    /** Languages matching [query] in any of their names or code, best (prefix) matches first. */
    fun search(query: String): List<Language> {
        val q = query.trim()
        if (q.isEmpty()) return ALL
        val hits = ALL.filter { l -> listOf(l.name, l.native, l.code, l.prompt).any { it.contains(q, ignoreCase = true) } }
        return hits.sortedBy { l -> if (l.name.startsWith(q, true) || l.native.startsWith(q, true) || l.code.equals(q, true)) 0 else 1 }
    }

    /** What AI engines are told: the dialect-aware name, or [text] as typed when it is not in the list. */
    fun promptName(text: String): String = find(text)?.prompt ?: text.trim()

    /** True when [text] is Arabic or an Arabic dialect. */
    fun isArabic(text: String): Boolean = find(text)?.arabic == true
}
