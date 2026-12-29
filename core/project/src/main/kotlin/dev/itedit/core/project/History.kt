package dev.itedit.core.project

/** Immutable undo/redo stack of document snapshots. Snapshots share structure, so 100 steps stay cheap. */
data class History<T>(
    val past: List<T> = emptyList(),
    val present: T,
    val future: List<T> = emptyList(),
    val limit: Int = 100,
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Record a new state. A no-op edit (equal state) is not recorded. Clears redo. */
    fun push(next: T): History<T> =
        if (next == present) this else copy(past = (past + present).takeLast(limit), present = next, future = emptyList())

    /** Replace the present without creating an undo step (e.g. live drag preview). */
    fun replace(next: T): History<T> = copy(present = next)

    /**
     * Merges the last [steps] pushes into one undo step: the state before the first of them stays, the ones in
     * between go. Only when [before] really is that state; otherwise (something else was pushed) nothing changes.
     */
    fun squash(steps: Int, before: T): History<T> {
        if (steps < 2) return this
        val at = past.size - steps
        return if (at >= 0 && past[at] == before) copy(past = past.take(at + 1)) else this
    }

    fun undo(): History<T> = if (!canUndo) this else copy(past = past.dropLast(1), present = past.last(), future = listOf(present) + future)

    fun redo(): History<T> = if (!canRedo) this else copy(past = past + present, present = future.first(), future = future.drop(1))
}
