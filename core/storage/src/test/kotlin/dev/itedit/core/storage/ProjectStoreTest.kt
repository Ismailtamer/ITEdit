package dev.itedit.core.storage

import org.junit.Test
import org.junit.Assert.assertEquals

class ProjectStoreTest {
    @Test fun sanitizeReplacesIllegalCharactersAndFallsBack() {
        assertEquals("Trip_ day 1_", ProjectStore.sanitize("Trip: day 1?"))
        assertEquals("Untitled", ProjectStore.sanitize("   "))
        assertEquals(80, ProjectStore.sanitize("x".repeat(200)).length.toLong())
    }

    @Test fun uniqueNameNeverReusesAnExistingFolder() {
        val existing = setOf("Untitled", "Untitled (2)")
        assertEquals("Untitled (3)", ProjectStore.uniqueName("Untitled") { it in existing })
        assertEquals("Trip", ProjectStore.uniqueName("Trip") { it in existing })
    }
}
