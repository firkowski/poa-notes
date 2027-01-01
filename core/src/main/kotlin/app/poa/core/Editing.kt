package app.poa.core

/** Replace [start]..[end] with [replacement], then select [selectionStart]..[selectionEnd]. */
data class TextEdit(
    val start: Int,
    val end: Int,
    val replacement: String,
    val selectionStart: Int,
    val selectionEnd: Int = selectionStart,
) {
    fun applyTo(text: String) = text.replaceRange(start, end, replacement)
}

/** Markdown-aware editing. Pure functions over text and cursor so they can be tested off-device. */
object Editing {
    private val listItem = Regex("^(\\s*)(?:([-*+])|(\\d+)([.)]))(\\s+)(\\[.] ?)?(.*)$")
    private val quote = Regex("^(\\s*>\\s?)(.*)$")
    private val task = Regex("^(\\s*(?:[-*+]|\\d+[.)])\\s+\\[)(.)(].*)$")
    private val bullet = Regex("^(\\s*)([-*+])(\\s+)(.*)$")
    private val heading = Regex("^(#{1,6})\\s+(.*)$")

    /** The smallest edit that turns [old] into [new]; keeps the cursor and undo history sensible. */
    fun diff(old: String, new: String, cursor: Int): TextEdit? {
        if (old == new) return null
        val max = minOf(old.length, new.length)
        var prefix = 0
        while (prefix < max && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < max - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
        val oldEnd = old.length - suffix
        val newEnd = new.length - suffix
        val newCursor = when {
            cursor <= prefix -> cursor
            cursor >= oldEnd -> cursor + (newEnd - oldEnd)
            else -> newEnd
        }
        return TextEdit(prefix, oldEnd, new.substring(prefix, newEnd), newCursor)
    }

    /** Continues (or ends) a list after a line break was typed just before [cursor]. */
    fun continueList(text: String, cursor: Int): TextEdit? {
        if (cursor < 1 || cursor > text.length || text[cursor - 1] != '\n') return null
        val lineStart = text.lastIndexOf('\n', cursor - 2) + 1
        if (cursor - 1 < lineStart) return null
        val line = text.substring(lineStart, cursor - 1)
        val item = listItem.find(line)
        if (item != null) {
            val (indent, mark, number, delimiter, gap, box, content) = item.destructured
            if (content.isBlank()) return TextEdit(lineStart, cursor, "", lineStart)
            val marker = if (mark.isNotEmpty()) mark else "${(number.toLongOrNull() ?: return null) + 1}$delimiter"
            val prefix = indent + marker + gap + if (box.isNotEmpty()) "[ ] " else ""
            return TextEdit(cursor, cursor, prefix, cursor + prefix.length)
        }
        val quoted = quote.find(line) ?: return null
        if (quoted.groupValues[2].isBlank()) return TextEdit(lineStart, cursor, "", lineStart)
        val prefix = quoted.groupValues[1]
        return TextEdit(cursor, cursor, prefix, cursor + prefix.length)
    }

    /** Wraps the selection in [mark], or removes it if it is already there. */
    fun toggleWrap(text: String, start: Int, end: Int, mark: String): TextEdit {
        val n = mark.length
        val selected = text.substring(start, end)
        if (start >= n && text.startsWith(mark, end) && text.startsWith(mark, start - n)) {
            return TextEdit(start - n, end + n, selected, start - n, end - n)
        }
        if (selected.length >= 2 * n && selected.startsWith(mark) && selected.endsWith(mark)) {
            val inner = selected.substring(n, selected.length - n)
            return TextEdit(start, end, inner, start, start + inner.length)
        }
        return TextEdit(start, end, mark + selected + mark, start + n, end + n)
    }

    /** Plain line → open task → done → open…, for every line the selection touches. */
    fun toggleTasks(text: String, start: Int, end: Int) = editLines(text, start, end) { line ->
        val existing = task.find(line)
        val item = bullet.find(line)
        when {
            existing != null -> setTask(line, existing.groupValues[2].isBlank())
            item != null -> item.destructured.let { (indent, mark, gap, rest) -> "$indent$mark$gap[ ] $rest" }
            else -> line.takeWhile { it == ' ' || it == '\t' }.let { "$it- [ ] ${line.drop(it.length)}" }
        }
    }

    fun toggleBullets(text: String, start: Int, end: Int) = editLines(text, start, end) { line ->
        val item = bullet.find(line)
        when {
            item != null -> item.groupValues[1] + item.groupValues[4].replace(Regex("^\\[.] "), "")
            else -> line.takeWhile { it == ' ' || it == '\t' }.let { "$it- ${line.drop(it.length)}" }
        }
    }

    /** None → # → ## → ### → none. */
    fun cycleHeading(text: String, start: Int, end: Int) = editLines(text, start, end) { line ->
        val found = heading.find(line)
        when {
            found == null -> "# $line"
            found.groupValues[1].length < 3 -> "#$line"
            else -> found.groupValues[2]
        }
    }

    private fun editLines(text: String, start: Int, end: Int, change: (String) -> String): TextEdit {
        val from = if (start == 0) 0 else text.lastIndexOf('\n', start - 1) + 1
        val to = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val old = text.substring(from, to)
        val lines = old.split("\n")
        val new = lines.joinToString("\n") { if (it.isBlank() && lines.size > 1) it else change(it) }
        val cursor = (to - end).let { from + new.length - it }.coerceIn(from, from + new.length)
        return if (start == end) TextEdit(from, to, new, cursor)
        else TextEdit(from, to, new, from, from + new.length)
    }

    private fun setTask(line: String, done: Boolean): String {
        val found = task.find(line) ?: return line
        return found.groupValues[1] + (if (done) "x" else " ") + found.groupValues[3]
    }

    /**
     * Flips the task shown as [expected] on [lineIndex]. The widget may be showing an older version
     * of the file, so the line has to match: if it moved, the nearest identical line is used, and if
     * it is gone (already ticked on the laptop, say) nothing happens.
     */
    fun toggleTaskLine(text: String, lineIndex: Int, expected: String): String? {
        if (task.find(expected) == null) return null
        val lines = text.split("\n").toMutableList()
        val index = lines.indices.filter { lines[it] == expected }.minByOrNull { kotlin.math.abs(it - lineIndex) }
            ?: return null
        lines[index] = setTask(expected, task.find(expected)!!.groupValues[2].isBlank())
        return lines.joinToString("\n")
    }

    /**
     * Adds an open task at the top level, like the desktop app does. It goes below the last open one,
     * so that a section with finished tasks can stay at the end of the note; without open tasks below
     * the last one, and otherwise at the end. Null if there is no title.
     */
    fun addTask(text: String, title: String): String? {
        val name = title.replace(Regex("\\s+"), " ").trim().ifEmpty { return null }
        val all = Markdown.parse(text).filter { it.type == BlockType.TASK }
        val level = all.minOfOrNull { it.level }
        val tasks = all.filter { it.level == level }
        val sibling = tasks.lastOrNull { !it.checked } ?: tasks.lastOrNull()
            ?: return text + (if (text.isEmpty() || text.endsWith("\n")) "" else "\n") + "- [ ] $name\n"

        val lines = text.split("\n").toMutableList()
        val (indent, mark, number, delimiter, gap) = listItem.find(sibling.source)!!.destructured
        val marker = mark.ifEmpty { "${number.toBigInteger().inc()}$delimiter" }
        // Only files that mix line endings still have a \r here; the source comes without.
        val ending = lines[sibling.line].substring(sibling.source.length)
        lines.add(endOfItem(lines, sibling.line), "$indent$marker$gap[ ] $name$ending")
        return lines.joinToString("\n")
    }

    /** The line after the item at [index]. Whatever is indented further belongs to it. */
    private fun endOfItem(lines: List<String>, index: Int): Int {
        fun indentation(line: String) = line.length - line.trimStart().length
        var end = index + 1
        while (end < lines.size && lines[end].isNotBlank() && indentation(lines[end]) > indentation(lines[index])) end++
        return end
    }
}
