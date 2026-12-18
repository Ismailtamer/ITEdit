package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstructionsTest {

    private val p = InstructionPreset(
        "1", "Cooking channel",
        text = "Use Egyptian Arabic. Keep brand names in English.",
        glossary = "# names\nIsmail\n- ITEdit\nreel = ريل\n\n",
    )

    @Test
    fun glossaryParsing() {
        assertEquals(listOf("Ismail" to null, "ITEdit" to null, "reel" to "ريل"), Instructions.glossary(p))
    }

    @Test
    fun textAiGetsNotesAndGlossaryAfterFormatRules() {
        val r = CaptionAi.request(CaptionAi.Task.TRANSLATE, listOf(SubtitleCue(0, 1_000_000, "hi")), "English", instructions = Instructions.forTextAi(p))
        val rules = r.system.indexOf("Reply with exactly")
        val notes = r.system.indexOf("Cooking channel")
        assertTrue(rules in 0 until notes)
        assertTrue("Use Egyptian Arabic" in r.system && "- reel = ريل" in r.system && "- Ismail" in r.system)
        assertEquals("", Instructions.forTextAi(null))
        assertEquals("", Instructions.forTextAi(InstructionPreset("2", "Empty")))
    }

    @Test
    fun speechPrompts() {
        assertEquals("Ismail, ITEdit, reel.", Instructions.forWhisper(p))
        assertNull(Instructions.forWhisper(p.copy(glossary = "")))
        val long = p.copy(glossary = (1..200).joinToString("\n") { "Term$it" })
        assertTrue(Instructions.forWhisper(long)!!.length <= Instructions.SPEECH_PROMPT_CHARS + 1)
        val g = Instructions.forSpeechAi(p)!!
        assertTrue("Egyptian Arabic" in g && "Spell these names and terms exactly: Ismail, ITEdit, reel." in g)
        val call = SpeechToText.geminiCall(ProviderConfig(AiProvider.GEMINI, true, "k"), ByteArray(4), "auto", false, instructions = g)
        assertTrue("Spell these names" in call.body)
    }

    @Test
    fun importAndRoundTrip() {
        var n = 0
        val id = { "id${n++}" }
        val back = Instructions.import(Instructions.encode(listOf(p)), "Imported", id)
        assertEquals(listOf(p.copy(id = "id0")), back)
        val terms = Instructions.import("reel = ريل\nstory = ستوري", "Imported", id).single()
        assertTrue(terms.text.isEmpty() && "story" in terms.glossary)
        val notes = Instructions.import("Always use Gulf Arabic.\nNo emojis.", "Imported", id).single()
        assertEquals("Always use Gulf Arabic.\nNo emojis.", notes.text)
        assertTrue(Instructions.import("   ", "Imported", id).isEmpty())
    }

    @Test
    fun formalArabicPicksTheMatchingSavedPromptElseTheActiveOne() {
        val other = InstructionPreset("1", "Gulf dialect", "Use Gulf Arabic.")
        val formal = InstructionPreset("2", "Formal Arabic (فصحى)", "Keep it news-like.")
        assertEquals(formal, Instructions.formalArabicPreset(listOf(other, formal), other))
        assertEquals(other, Instructions.formalArabicPreset(listOf(other), other))
        assertEquals(null, Instructions.formalArabicPreset(emptyList(), null))
        assertEquals(Instructions.FORMAL_ARABIC_NOTE, Instructions.forFormalArabic(null))
        assertTrue(Instructions.forFormalArabic(formal).endsWith("The user's notes: Keep it news-like."))
    }
}
