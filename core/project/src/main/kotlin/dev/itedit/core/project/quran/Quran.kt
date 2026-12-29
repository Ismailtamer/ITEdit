package dev.itedit.core.project.quran

/** One verse: [surah] 1..114, [ayah] from 1. */
data class VerseRef(val surah: Int, val ayah: Int) : Comparable<VerseRef> {
    override fun compareTo(other: VerseRef) = compareValuesBy(this, other, { it.surah }, { it.ayah })
    override fun toString() = "$surah:$ayah"
}

data class Surah(val number: Int, val nameAr: String, val name: String, val meaning: String, val verses: Int)

/** A run of verses in one surah, [from]..[to] inclusive. */
data class VerseRange(val surah: Int, val from: Int, val to: Int) {
    init { require(from in 1..to) { "Bad verse range $surah:$from-$to" } }
    override fun toString() = if (from == to) "$surah:$from" else "$surah:$from-$to"
}

/**
 * The Quran text, exactly as published by the Tanzil Project (Uthmani script, Hafs). The file in resources is
 * Tanzil's own download, unchanged, with its copyright block: nothing here ever writes, corrects or generates verse
 * text. Speech recognition and AI may only help to find WHICH verse it is; what gets captioned always comes from
 * this file. Terms: https://tanzil.net/docs/text_license (verbatim copies only, source clearly indicated, link to tanzil.net).
 */
class Quran private constructor(private val verses: Map<VerseRef, String>, val surahs: List<Surah>) {

    fun surah(number: Int): Surah = surahs[number - 1]

    /** The verse text, or null for a verse that does not exist. */
    fun verse(ref: VerseRef): String? = verses[ref]

    fun verses(range: VerseRange): List<Pair<VerseRef, String>> =
        (range.from..range.to).mapNotNull { a -> VerseRef(range.surah, a).let { r -> verses[r]?.let { r to it } } }

    /** Whether [range] names real verses only. */
    fun isValid(range: VerseRange) = range.surah in 1..114 && range.to <= surah(range.surah).verses

    /** Every verse in reading order (6,236). */
    fun all(): List<Pair<VerseRef, String>> = verses.entries.sortedBy { it.key }.map { it.key to it.value }

    /**
     * The words of [range] as caption lines: one verse is cut at word boundaries into lines of at most
     * [maxWords] words; text is only split, never changed. Lines are joined with '\n' (a script for ScriptAlign).
     */
    fun script(range: VerseRange, maxWords: Int = 6): String =
        verses(range).flatMap { (_, text) -> lines(text, maxWords) }.joinToString("\n")

    companion object {
        const val SOURCE = "Tanzil Project"
        const val SOURCE_URL = "https://tanzil.net"
        const val LICENSE = "CC BY 3.0, verbatim text"

        /** Credit shown wherever verse text is used. */
        const val CREDIT = "Quran text: $SOURCE ($SOURCE_URL), unchanged. $LICENSE."

        /** Loads the bundled Tanzil text. Takes about a second on a phone, so keep the result ([instance]). */
        fun load(): Quran {
            val text = Quran::class.java.getResourceAsStream("/quran/quran-uthmani.txt")!!.use { String(it.readBytes(), Charsets.UTF_8) }
            val names = Quran::class.java.getResourceAsStream("/quran/surahs.tsv")!!.use { String(it.readBytes(), Charsets.UTF_8) }
            return parse(text, names)
        }

        val instance: Quran by lazy { load() }

        internal fun parse(text: String, surahTable: String): Quran {
            val map = LinkedHashMap<VerseRef, String>(6300)
            // Tanzil's file puts the basmala (surah 1, verse 1, as the file itself writes it) in front of verse 1 of every other surah but the ninth.
            var basmala: String? = null
            for (line in text.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split('|', limit = 3)
                if (parts.size != 3) continue
                val ref = VerseRef(parts[0].toInt(), parts[1].toInt())
                var verse = parts[2].trim()
                if (ref == VerseRef(1, 1)) basmala = verse
                else if (ref.ayah == 1 && ref.surah != 9) verse = withoutBasmala(verse, basmala!!)
                map[ref] = verse
            }
            val surahs = surahTable.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
                val f = l.split('\t')
                Surah(f[0].toInt(), f[1], f[2], f[3], f[5].toInt())
            }.toList()
            return Quran(map, surahs)
        }

        /** [verse] without the basmala in front (the file spells it slightly differently in surahs 95 and 97, so the words are compared by letters). */
        private fun withoutBasmala(verse: String, basmala: String): String {
            val b = basmala.split(' ')
            val w = verse.split(' ')
            val same = w.size > b.size && b.indices.all { QuranMatcher.key(w[it]) == QuranMatcher.key(b[it]) }
            return if (same) w.drop(b.size).joinToString(" ") else verse
        }

        /** Splits [text] at spaces into lines of at most [maxWords] words, balanced so no line is a single dangling word. */
        fun lines(text: String, maxWords: Int): List<String> {
            val words = text.split(' ').filter { it.isNotEmpty() }
            if (words.size <= maxWords) return listOf(words.joinToString(" "))
            val count = (words.size + maxWords - 1) / maxWords
            val out = ArrayList<String>(count)
            var at = 0
            for (i in 0 until count) {
                val take = (words.size - at + (count - i) - 1) / (count - i)
                out += words.subList(at, at + take).joinToString(" ")
                at += take
            }
            return out
        }
    }
}
