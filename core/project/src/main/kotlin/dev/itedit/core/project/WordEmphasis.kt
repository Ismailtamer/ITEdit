package dev.itedit.core.project

import kotlinx.serialization.Serializable

/**
 * Key-word emphasis for captions, like the auto-highlight and auto-emoji of AutoCut's AutoCaptions: important words
 * get an accent colour and a bigger size, and fitting words get an emoji above them. All off by default.
 */
@Serializable
data class WordEmphasis(
    val keywords: Boolean = false,
    /** Words to always emphasise (compared without case and punctuation); empty = pick automatically. */
    val list: List<String> = emptyList(),
    val color: Int = 0xFFFFE14D.toInt(),
    /** 1..1.6: size of an emphasised word. */
    val scale: Float = 1.2f,
    val emoji: Boolean = false,
) {
    val isOn: Boolean get() = keywords || emoji
}

object WordEmphasisMath {
    private val STOP = setOf(
        "the", "and", "that", "this", "with", "have", "from", "they", "will", "would", "there", "their", "what", "about",
        "which", "when", "your", "been", "were", "because", "could", "should", "just", "like", "then", "than", "into",
        "في", "من", "على", "إلى", "التي", "الذي", "هذا", "هذه", "ذلك", "كان", "عن", "مع", "لكن", "كل", "ما", "لا",
    )

    private val EMOJI = mapOf(
        "love" to "❤️", "heart" to "❤️", "fire" to "🔥", "hot" to "🔥", "money" to "💰", "cash" to "💰", "rich" to "💰",
        "happy" to "😊", "smile" to "😊", "laugh" to "😂", "funny" to "😂", "sad" to "😢", "cry" to "😢", "angry" to "😡",
        "star" to "⭐", "win" to "🏆", "winner" to "🏆", "success" to "🏆", "idea" to "💡", "time" to "⏰", "music" to "🎵",
        "song" to "🎵", "food" to "🍕", "pizza" to "🍕", "coffee" to "☕", "world" to "🌍", "earth" to "🌍", "sun" to "☀️",
        "rain" to "🌧️", "car" to "🚗", "phone" to "📱", "home" to "🏠", "house" to "🏠", "party" to "🎉", "celebrate" to "🎉",
        "wow" to "😮", "cool" to "😎", "think" to "🤔", "strong" to "💪", "power" to "💪", "game" to "🎮", "dream" to "🌙",
        "حب" to "❤️", "قلب" to "❤️", "نار" to "🔥", "مال" to "💰", "فلوس" to "💰", "سعيد" to "😊", "فرح" to "😊",
        "ضحك" to "😂", "حزين" to "😢", "بكاء" to "😢", "غضب" to "😡", "نجمة" to "⭐", "فوز" to "🏆", "نجاح" to "🏆",
        "فكرة" to "💡", "وقت" to "⏰", "موسيقى" to "🎵", "أغنية" to "🎵", "طعام" to "🍕", "قهوة" to "☕", "عالم" to "🌍",
        "شمس" to "☀️", "مطر" to "🌧️", "سيارة" to "🚗", "هاتف" to "📱", "بيت" to "🏠", "منزل" to "🏠", "حفلة" to "🎉",
        "قوة" to "💪", "لعبة" to "🎮", "حلم" to "🌙", "الله" to "🤲", "سلام" to "🕊️", "دعاء" to "🤲",
    )

    /** Letters and digits only, lower case; Arabic diacritics and tatweel removed, so lookups match. */
    fun clean(word: String): String =
        word.filter { it.isLetterOrDigit() }.lowercase().filterNot { it in '\u064B'..'\u065F' || it == '\u0640' }

    /** Whether [word] is a key word: in the user's [WordEmphasis.list] if there is one, else numbers, SHOUTING and long uncommon words. */
    fun isKeyword(e: WordEmphasis, word: String): Boolean {
        if (!e.keywords) return false
        val c = clean(word)
        if (c.isEmpty()) return false
        if (e.list.isNotEmpty()) return e.list.any { clean(it) == c }
        val letters = word.filter { it.isLetter() }
        return c.any { it.isDigit() } ||
            (letters.length >= 2 && letters.all { it.isUpperCase() }) ||
            (c.length >= 7 && c !in STOP) ||
            word.endsWith("!")
    }

    /** The emoji for [word] (English or Arabic, with or without the "ال" article), or null. */
    fun emojiFor(e: WordEmphasis, word: String): String? {
        if (!e.emoji) return null
        val c = clean(word)
        return EMOJI[c] ?: if (c.startsWith("ال") && c.length > 3) EMOJI[c.drop(2)] else null
    }
}
