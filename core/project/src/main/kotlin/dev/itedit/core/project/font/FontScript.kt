package dev.itedit.core.project.font

/**
 * Writing systems a font can be designed for, each with a two-word sample ("hello world") in that script.
 * [iso] is the ISO 15924 code Google Fonts uses for `primaryScript`; [subsets] are Google Fonts subset names.
 */
enum class FontScript(val label: String, val sample: String, val iso: Set<String>, val subsets: Set<String>, val rtl: Boolean = false) {
    ARABIC("Arabic", "مرحبا بالعالم", setOf("Arab"), setOf("arabic"), rtl = true),
    HEBREW("Hebrew", "שלום עולם", setOf("Hebr"), setOf("hebrew"), rtl = true),
    DEVANAGARI("Devanagari", "नमस्ते दुनिया", setOf("Deva"), setOf("devanagari")),
    BENGALI("Bengali", "হ্যালো বিশ্ব", setOf("Beng"), setOf("bengali")),
    GURMUKHI("Gurmukhi", "ਹੈਲੋ ਦੁਨੀਆ", setOf("Guru"), setOf("gurmukhi")),
    GUJARATI("Gujarati", "નમસ્તે દુનિયા", setOf("Gujr"), setOf("gujarati")),
    TAMIL("Tamil", "வணக்கம் உலகம்", setOf("Taml"), setOf("tamil")),
    TELUGU("Telugu", "హలో ప్రపంచం", setOf("Telu"), setOf("telugu")),
    KANNADA("Kannada", "ಹಲೋ ಜಗತ್ತು", setOf("Knda"), setOf("kannada")),
    MALAYALAM("Malayalam", "ഹലോ ലോകം", setOf("Mlym"), setOf("malayalam")),
    SINHALA("Sinhala", "හෙලෝ ලෝකය", setOf("Sinh"), setOf("sinhala")),
    THAI("Thai", "สวัสดี ชาวโลก", setOf("Thai"), setOf("thai")),
    KOREAN("Korean", "안녕하세요 세계", setOf("Kore", "Hang"), setOf("korean")),
    JAPANESE("Japanese", "こんにちは 世界", setOf("Jpan", "Hira", "Kana"), setOf("japanese")),
    CHINESE("Chinese", "你好 世界", setOf("Hans", "Hant", "Hani"), setOf("chinese-simplified", "chinese-traditional", "chinese-hongkong")),
    ARMENIAN("Armenian", "Բարեւ աշխարհ", setOf("Armn"), setOf("armenian")),
    GEORGIAN("Georgian", "გამარჯობა მსოფლიო", setOf("Geor"), setOf("georgian")),
    LATIN("Latin", "Hello World", setOf("Latn"), setOf("latin")),
    CYRILLIC("Cyrillic", "Привет мир", setOf("Cyrl"), setOf("cyrillic")),
    GREEK("Greek", "Γειά σου κόσμε", setOf("Grek"), setOf("greek")),
    ;

    /** Code points the font must map to show [sample] (spaces excluded). */
    val codePoints: IntArray get() = sample.codePoints().filter { !Character.isWhitespace(it) }.toArray()

    companion object {
        /**
         * The script a font file was designed for. Order matters: most Arabic, Indic or CJK fonts also carry Latin
         * letters, so those scripts are tried first; Latin beats Cyrillic and Greek, which many Latin fonts include.
         */
        fun detect(covers: (Int) -> Boolean): FontScript? =
            entries.firstOrNull { script -> script.codePoints.all(covers) }

        /** Every script the font fully covers, primary first. */
        fun coverage(covers: (Int) -> Boolean): List<FontScript> = entries.filter { it.codePoints.all(covers) }

        /** Script of a Google Fonts family from its catalog entry. */
        fun forGoogle(primaryScript: String?, subsets: List<String>): FontScript {
            primaryScript?.takeIf { it.isNotBlank() }?.let { code -> entries.firstOrNull { code in it.iso }?.let { return it } }
            if ("latin" in subsets) return LATIN
            return entries.firstOrNull { script -> subsets.any { it in script.subsets } } ?: LATIN
        }
    }
}
