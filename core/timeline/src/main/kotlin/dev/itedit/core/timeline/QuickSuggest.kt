package dev.itedit.core.timeline

/** Picks the suggested quick tools for one kind of selection (clip, caption, song...). */
object QuickSuggest {
    const val COUNT = 3

    /**
     * Up to [COUNT] labels from [available]: the ones used most for this kind ([uses] > 0, ties keep the order of
     * [available]), then [starters] fill the rest so a new install still gets suggestions.
     */
    fun pick(uses: Map<String, Int>, starters: List<String>, available: List<String>): List<String> {
        val used = available.withIndex().filter { (uses[it.value] ?: 0) > 0 }
            .sortedWith(compareByDescending<IndexedValue<String>> { uses[it.value] ?: 0 }.thenBy { it.index })
            .map { it.value }
        return (used + starters.filter { it in available }).distinct().take(COUNT)
    }
}
