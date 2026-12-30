package app.poa.ui

/** Undo and redo. Typing in one go is undone a word at a time rather than a letter at a time. */
class History {
    data class Change(val start: Int, val before: String, val after: String)

    private val done = ArrayDeque<Change>()
    private val undone = ArrayDeque<Change>()
    private var characters = 0

    val canUndo get() = done.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()

    fun record(change: Change) {
        if (change.before == change.after) return
        undone.clear()
        val last = done.lastOrNull()
        val continues = last != null && last.before.isEmpty() && change.before.isEmpty() && change.after.length == 1 &&
            change.start == last.start + last.after.length && !(change.after[0].isWhitespace() && !last.after.last().isWhitespace())
        if (continues) done[done.size - 1] = last.copy(after = last.after + change.after) else done += change
        characters += change.before.length + change.after.length
        while (characters > MAX_CHARACTERS && done.size > 1) done.removeFirst().let { characters -= it.before.length + it.after.length }
    }

    fun undo(): Change? = done.removeLastOrNull()?.also { undone += it }
        ?.let { Change(it.start, it.after, it.before) }

    fun redo(): Change? = undone.removeLastOrNull()?.also { done += it }

    private companion object {
        const val MAX_CHARACTERS = 2_000_000
    }
}
