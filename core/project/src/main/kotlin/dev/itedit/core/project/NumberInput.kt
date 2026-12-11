package dev.itedit.core.project

/** Typed numbers for exact values (N-31): "1.07", "1,07", "1.07x", "50%", "-12°", Arabic-Indic digits. */
object NumberInput {
    fun parse(text: String): Float? {
        val t = buildString {
            for (ch in text.trim()) {
                when (ch) {
                    in '٠'..'٩' -> append('0' + (ch - '٠'))
                    in '۰'..'۹' -> append('0' + (ch - '۰'))
                    ',', '٫' -> append('.')
                    '−' -> append('-')
                    '%', 'x', 'X', '×', '°', ' ' -> Unit
                    else -> append(ch)
                }
            }
        }
        return t.toFloatOrNull()?.takeIf { it.isFinite() }
    }
}
