package dev.itedit.core.ai

import dev.itedit.core.project.EditSteps
import dev.itedit.core.timeline.TransitionKind

/**
 * "Tell ITEdit what to do" with no internet and no key: keyword rules for Arabic and English that map a sentence to
 * the same fixed steps the AI uses. Pure and instant. It understands fewer phrasings than an AI engine, so the sheet
 * only falls back to it when no engine answers; the user still reviews every step before it runs.
 */
object OfflineCommands {

    /** Lower-case, strip Arabic marks, unify alef/teh marbuta/yeh so "صفراء" and "الصفراء" share a stem. */
    internal fun normalize(s: String): String = buildString {
        for (c in s.lowercase()) when (c) {
            in '\u064B'..'\u065F', '\u0640' -> {}
            'أ', 'إ', 'آ' -> append('ا')
            'ة' -> append('ه')
            'ى' -> append('ي')
            else -> append(c)
        }
    }

    private fun has(t: String, vararg words: String) = words.any { t.contains(it) }

    private val COLORS = listOf(
        "yellow" to listOf("yellow", "صفر"), "red" to listOf("red", "حمر"), "white" to listOf("white", "بيض"),
        "black" to listOf("black", "سود"), "blue" to listOf("blue", "زرق"), "green" to listOf("green", "خضر"),
        "orange" to listOf("orange", "برتقال"), "pink" to listOf("pink", "وردي", "ورديه"), "purple" to listOf("purple", "بنفسج"),
        "gold" to listOf("gold", "ذهب"), "cyan" to listOf("cyan", "سماوي"),
    )

    private val TRANSITIONS = listOf(
        TransitionKind.ZOOM_IN to listOf("zoom in", "تكبير"), TransitionKind.ZOOM_OUT to listOf("zoom out", "تصغير"),
        TransitionKind.SLIDE_LEFT to listOf("slide left", "انزلاق"), TransitionKind.SLIDE_UP to listOf("slide up"),
        TransitionKind.FADE_BLACK to listOf("fade", "تلاشي", "تلاشى"), TransitionKind.FLASH_WHITE to listOf("flash", "وميض"),
        TransitionKind.SPIN to listOf("spin", "دوران"), TransitionKind.BLUR to listOf("blur", "ضبابي", "تمويه"),
        TransitionKind.GLITCH to listOf("glitch", "خلل"),
    )

    private val UM = Regex("\\b(u+m+s?|u+h+s?|er+m*)\\b")

    fun parse(command: String, sentences: List<String> = emptyList()): EditSteps.Plan {
        val t = normalize(command)
        val steps = mutableListOf<EditSteps.Step>()

        cutSentences(t, sentences)?.let { steps += it }
        if (has(t, "silence", "pause", "dead air", "فراغ", "صمت", "سكت", "وقفه", "وقفات")) steps += EditSteps.RemoveSilences
        if (has(t, "filler", "hesitat", "تردد", "حشو", "احم", "اممم") || UM.containsMatchIn(t)) {
            steps += EditSteps.RemoveFillers(has(t, "you know", "i mean", "tics", "tic ", "verbal", "تكرار", "تعابير"))
        }

        val isCaption = has(t, "caption", "subtitle", "ترجم", "كابش", "نصوص", "النص")
        if (isCaption) {
            val color = COLORS.firstOrNull { (_, ws) -> has(t, *ws.toTypedArray()) }?.first?.let(CommandAi::color)
            val highlight = has(t, "highlight", "هايلايت", "تمييز", "تظليل")
            val look = EditSteps.CaptionLook(
                color = color.takeIf { !highlight },
                highlight = color.takeIf { highlight },
                position = when {
                    has(t, "top", "اعلي", "فوق") -> 0.12f
                    has(t, "middle", "center", "وسط") -> 0.5f
                    has(t, "bottom", "اسفل", "تحت") -> 0.88f
                    else -> null
                },
                size = when {
                    has(t, "small", "صغير") -> 0.04f
                    has(t, "medium", "متوسط") -> 0.055f
                    has(t, "large", "big", "كبير", "اكبر") -> 0.075f
                    else -> null
                },
                bold = true.takeIf { has(t, "bold", "عريض", "غامق", "سميك") },
                uppercase = true.takeIf { has(t, "uppercase", "all caps", "capital") },
            )
            if (look != EditSteps.CaptionLook()) steps += look
        }

        if (has(t, "transition", "انتقال", "تلاشي", "تلاشى", "وميض")) {
            steps += EditSteps.Transitions(TRANSITIONS.firstOrNull { (_, ws) -> has(t, *ws.toTypedArray()) }?.first ?: TransitionKind.FADE_BLACK)
        }
        if (has(t, "beat", "rhythm", "ايقاع", "نبض", "الموسيقي", "الموسيقى")) steps += EditSteps.SnapToBeats

        val unsupported = if (steps.isEmpty()) listOf(command.trim().take(80)) else emptyList()
        return EditSteps.Plan(steps.distinct(), unsupported)
    }

    private val ABOUT = listOf("about ", "mentioning ", "where i say ", "where he says ", "عن ", "يتحدث عن", "تتحدث عن", "التي تقول ", "يقول ", "فيها ")

    /** "Cut the sentence about the price": delete numbered sentences containing the word(s) after "about". */
    private fun cutSentences(t: String, sentences: List<String>): EditSteps.CutSentences? {
        if (sentences.isEmpty() || !has(t, "cut", "delete", "remove", "drop", "احذف", "امسح", "شيل", "قص", "ازل")) return null
        if (!has(t, "sentence", "line", "part", "جمله", "جملتي", "الجمل", "مقطع")) return null
        val topic = ABOUT.mapNotNull { a -> t.indexOf(a).takeIf { it >= 0 }?.let { t.substring(it + a.length) } }.firstOrNull() ?: return null
        val words = topic.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in STOP }
        if (words.isEmpty()) return null
        val hits = sentences.withIndex().filter { (_, s) -> val n = normalize(s); words.all { n.contains(it.removePrefix("ال")) } }.map { it.index + 1 }
        return hits.takeIf { it.isNotEmpty() }?.let { EditSteps.CutSentences(it) }
    }

    private val STOP = setOf("the", "and", "this", "that", "from", "video", "with", "من", "في", "الفيديو", "هذا", "هذه")
}
