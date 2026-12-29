package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals

class QuickSuggestTest {
    private val all = listOf("Edit", "Split", "Speed", "Mask", "Volume")

    @Test fun newInstallUsesStarters() =
        assertEquals(listOf("Split", "Speed", "Mask"), QuickSuggest.pick(emptyMap(), listOf("Split", "Speed", "Mask", "Edit"), all))

    @Test fun mostUsedComeFirstThenStarters() =
        assertEquals(listOf("Volume", "Mask", "Split"), QuickSuggest.pick(mapOf("Volume" to 5, "Mask" to 2), listOf("Split", "Edit"), all))

    @Test fun unavailableToolsAreSkipped() =
        assertEquals(listOf("Edit", "Split"), QuickSuggest.pick(mapOf("Gone" to 9), listOf("Nope", "Edit", "Split"), all))
}
