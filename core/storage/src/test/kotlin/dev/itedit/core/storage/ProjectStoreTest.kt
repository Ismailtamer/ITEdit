package dev.itedit.core.storage

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectStoreTest {
    @Test fun sanitizeReplacesIllegalCharactersAndFallsBack() {
        assertEquals("Trip_ day 1_", ProjectStore.sanitize("Trip: day 1?"))
        assertEquals("Untitled", ProjectStore.sanitize("   "))
        assertEquals(80, ProjectStore.sanitize("x".repeat(200)).length)
    }
}
