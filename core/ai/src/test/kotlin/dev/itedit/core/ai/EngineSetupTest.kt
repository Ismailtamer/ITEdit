package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineSetupTest {

    @Test
    fun fieldsShowOnlyWhatEachProviderNeeds() {
        assertEquals(listOf(EngineSetup.Field.KEY, EngineSetup.Field.MODEL), EngineSetup.fields(AiProvider.GEMINI))
        assertEquals(listOf(EngineSetup.Field.ADDRESS, EngineSetup.Field.MODEL), EngineSetup.fields(AiProvider.OLLAMA))
        assertEquals(emptyList(), EngineSetup.fields(AiProvider.CLIPBOARD))
    }

    @Test
    fun groupsPutPaidProvidersApart() {
        val groups = EngineSetup.byGroup()
        assertEquals(listOf(EngineSetup.Group.FREE, EngineSetup.Group.LOCAL, EngineSetup.Group.PAID), groups.keys.toList())
        assertTrue(AiProvider.GEMINI in groups.getValue(EngineSetup.Group.FREE))
        assertTrue(AiProvider.ANTHROPIC in groups.getValue(EngineSetup.Group.PAID))
        assertTrue(AiProvider.QWEN in groups.getValue(EngineSetup.Group.PAID))
        assertTrue(groups.values.flatten().none { it == AiProvider.ADDED })
    }

    @Test
    fun keyChecks() {
        assertEquals("Paste your API key", EngineSetup.keyProblem(AiProvider.GEMINI, " ", hasSaved = false))
        assertNull(EngineSetup.keyProblem(AiProvider.GEMINI, "", hasSaved = true))
        assertNotNull(EngineSetup.keyProblem(AiProvider.GEMINI, "AIza abc def ghi jkl mno", hasSaved = false))
        assertNotNull(EngineSetup.keyProblem(AiProvider.GEMINI, "AIza123", hasSaved = false))
        assertNull(EngineSetup.keyProblem(AiProvider.GEMINI, "  AIzaSyA1234567890abcdefg  ", hasSaved = false))
        assertNull(EngineSetup.keyProblem(AiProvider.OLLAMA, "", hasSaved = false))
    }

    @Test
    fun keyHintIsSoft() {
        assertNotNull(EngineSetup.keyHint(AiProvider.ANTHROPIC, "sk-proj-1234567890abcdef"))
        assertNull(EngineSetup.keyHint(AiProvider.ANTHROPIC, "sk-ant-1234567890abcdef"))
        assertNull(EngineSetup.keyHint(AiProvider.DEEPSEEK, "anything-goes-here-123"))
        // A hint alone never blocks.
        assertNull(EngineSetup.keyProblem(AiProvider.ANTHROPIC, "sk-proj-1234567890abcdef", hasSaved = false))
    }

    @Test
    fun problemsCombineKeyAndConfig() {
        val cfg = ProviderConfig(AiProvider.OPENROUTER, enabled = true, model = "gpt-paid")
        assertEquals(2, EngineSetup.problems(cfg, "", hasSaved = false).size)
        assertTrue(EngineSetup.problems(cfg.copy(model = "openrouter/free"), "sk-or-1234567890abcdef", hasSaved = false).isEmpty())
    }

    @Test
    fun usedByNamesEveryFunctionAndFlagsSharedEngines() {
        assertTrue(EngineSetup.usedBy(AiProvider.GEMINI).startsWith("Used for both"))
        assertTrue(EngineSetup.usedBy(AiProvider.COHERE).contains("Auto captions"))
        assertTrue(EngineSetup.usedBy(AiProvider.DEEPSEEK).contains("translation"))
    }
}
