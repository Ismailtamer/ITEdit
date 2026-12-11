package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NumberInputTest {
    @Test fun parsesUnitsAndLocales() {
        assertEquals(1.07f, NumberInput.parse("1.07x"))
        assertEquals(1.07f, NumberInput.parse(" 1,07 "))
        assertEquals(50f, NumberInput.parse("50%"))
        assertEquals(-12f, NumberInput.parse("−12°"))
        assertEquals(2.5f, NumberInput.parse("٢٫٥"))
        assertNull(NumberInput.parse("abc"))
        assertNull(NumberInput.parse(""))
    }
}
