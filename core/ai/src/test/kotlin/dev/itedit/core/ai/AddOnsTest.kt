package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AddOnsTest {
    @Test fun idsAreUniqueAndReposAreLinks() {
        assertEquals(AddOns.all.size, AddOns.all.map { it.id }.toSet().size)
        assertTrue(AddOns.all.all { it.repo.startsWith("https://") })
    }

    @Test fun everyVoiceEngineIsListed() {
        assertEquals(VoiceEngines.BUILT_IN.map { it.id }, AddOns.inGroup(AddOnGroup.VOICE).map { it.id })
        assertEquals(listOf("ytdlp", "cobalt"), AddOns.inGroup(AddOnGroup.DOWNLOADER).map { it.id })
        assertEquals(listOf("openverse", "realsfx", "earshot"), AddOns.inGroup(AddOnGroup.SOUND).map { it.id })
    }
}
