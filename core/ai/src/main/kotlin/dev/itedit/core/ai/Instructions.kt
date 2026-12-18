package dev.itedit.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The user's saved standing instructions for AI caption work: free [text] (style, dialect, tone, rules) and a
 * [glossary], one term per line, optionally "term = translation". Several named presets; one is active.
 */
@Serializable
data class InstructionPreset(val id: String, val name: String, val text: String = "", val glossary: String = "") {
    val blank: Boolean get() = text.isBlank() && glossary.isBlank()
}

/** Turns presets into prompt text for each engine type, and stores/imports them. Pure, so it is unit tested. */
object Instructions {

    /** Whisper reads about 224 tokens of prompt; keep the vocabulary hint well under that. */
    const val SPEECH_PROMPT_CHARS = 600

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val listSerializer = ListSerializer(InstructionPreset.serializer())

    fun encode(presets: List<InstructionPreset>): String = json.encodeToString(listSerializer, presets)

    fun decode(text: String?): List<InstructionPreset> =
        text?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()

    /** Glossary entries: (term, translation or null), blank lines and "#" comments skipped. */
    fun glossary(p: InstructionPreset): List<Pair<String, String?>> = p.glossary.lines()
        .map { it.trim().removePrefix("-").trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            val i = line.indexOf('=')
            if (i < 0) line to null else line.substring(0, i).trim() to line.substring(i + 1).trim().ifEmpty { null }
        }
        .filter { it.first.isNotEmpty() }

    /** Standing note for "Formal Arabic": captions are written in Modern Standard Arabic, whatever dialect is spoken. */
    const val FORMAL_ARABIC_NOTE =
        "Write every caption in formal Modern Standard Arabic (Fusha), not in dialect: turn colloquial speech into correct formal Arabic and keep names and numbers."

    private val formalArabicName = Regex("formal|fusha|\\bmsa\\b|فصحى|فصيح", RegexOption.IGNORE_CASE)

    /** The saved prompt meant for formal Arabic (by its name), else the [active] one, else null. */
    fun formalArabicPreset(presets: List<InstructionPreset>, active: InstructionPreset?): InstructionPreset? =
        presets.firstOrNull { formalArabicName.containsMatchIn(it.name) && !it.blank } ?: active

    /** Speech-engine notes for formal Arabic: the standing note plus the saved prompt's own notes. */
    fun forFormalArabic(p: InstructionPreset?): String = listOfNotNull(FORMAL_ARABIC_NOTE, forSpeechAi(p)).joinToString(" ")

    /** Text appended to a text AI's system prompt (translation, caption fixes), or "" when there is nothing. */
    fun forTextAi(p: InstructionPreset?): String {
        if (p == null || p.blank) return ""
        val terms = glossary(p)
        return buildString {
            append("\n\nThe user's saved instructions (\"${p.name}\"). Follow them, but never change the reply format above.")
            if (p.text.isNotBlank()) append("\n").append(p.text.trim())
            if (terms.isNotEmpty()) {
                append("\nGlossary: always write these names and terms exactly like this; \"a = b\" means write a as b in a translation:")
                terms.forEach { (a, b) -> append("\n- ").append(if (b == null) a else "$a = $b") }
            }
        }
    }

    /**
     * Instructions for a speech engine that reads a full prompt (Gemini): the text plus glossary terms, or null.
     * Translations are left out, since captioning writes what is said.
     */
    fun forSpeechAi(p: InstructionPreset?): String? {
        if (p == null || p.blank) return null
        val terms = glossary(p).map { it.first }
        return buildString {
            if (p.text.isNotBlank()) append("The user's notes: ").append(p.text.trim())
            if (terms.isNotEmpty()) append(if (isEmpty()) "" else " ").append("Spell these names and terms exactly: ").append(terms.joinToString(", ")).append('.')
        }.ifEmpty { null }
    }

    /**
     * Vocabulary hint for Whisper-style engines (initial prompt): glossary terms only, since Whisper copies the
     * prompt's style rather than following instructions. Null when the glossary is empty.
     */
    fun forWhisper(p: InstructionPreset?): String? {
        val terms = p?.let { glossary(it).map { t -> t.first } }.orEmpty()
        if (terms.isEmpty()) return null
        val out = StringBuilder()
        for (t in terms) {
            if (out.length + t.length + 2 > SPEECH_PROMPT_CHARS) break
            if (out.isNotEmpty()) out.append(", ")
            out.append(t)
        }
        return "$out."
    }

    /**
     * Presets from pasted text: an export from [encode] (or one preset as JSON) keeps its presets with fresh ids;
     * anything else becomes one preset named [name] whose lines go to the glossary when they all look like
     * "term = translation", else to the instructions text.
     */
    fun import(text: String, name: String, newId: () -> String): List<InstructionPreset> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        val parsed = decode(t).ifEmpty {
            runCatching { listOf(json.decodeFromString(InstructionPreset.serializer(), t)) }.getOrDefault(emptyList())
        }
        if (parsed.isNotEmpty()) return parsed.map { it.copy(id = newId(), name = it.name.ifBlank { name }) }
        val lines = t.lines().filter { it.isNotBlank() }
        val allTerms = lines.all { '=' in it && it.length < 120 }
        return listOf(if (allTerms) InstructionPreset(newId(), name, glossary = t) else InstructionPreset(newId(), name, text = t))
    }
}
