package app.poa.core

enum class Style { BOLD, ITALIC, STRIKE, CODE, HIGHLIGHT, TAG, LINK, WIKILINK }

/** [target] is the URL of a LINK or the note name of a WIKILINK. */
data class StyleSpan(val start: Int, val end: Int, val style: Style, val target: String? = null)

data class RichText(val text: String, val spans: List<StyleSpan> = emptyList())

enum class BlockType { PARAGRAPH, HEADING, TASK, BULLET, ORDERED, QUOTE, CODE, TABLE, RULE }

/**
 * One rendered row. [line] is the index of its first source line and [source] that line verbatim,
 * which is what lets a tick in the widget find its way back into the file.
 */
data class Block(
    val type: BlockType,
    val line: Int,
    val content: RichText,
    val source: String = "",
    val level: Int = 0,
    val marker: String = "",
    val checked: Boolean = false,
)

/**
 * A small Markdown reader covering what Obsidian notes use day to day: headings, lists, tasks,
 * quotes and callouts, code, tables, links, wikilinks, tags, highlights and frontmatter.
 */
object Markdown {
    private val heading = Regex("^ {0,3}(#{1,6})(?:\\s+(.*?))?(?:\\s+#+)?\\s*$")
    private val task = Regex("^(\\s*)(?:[-*+]|\\d+[.)])\\s+\\[(.)](?:\\s+(.*))?$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val ordered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val quote = Regex("^ {0,3}((?:>\\s?)+)(.*)$")
    private val callout = Regex("^\\[!([\\w-]+)][+-]?\\s*(.*)$")
    private val rule = Regex("^ {0,3}(?:(?:-\\s*){3,}|(?:\\*\\s*){3,}|(?:_\\s*){3,})$")
    private val fence = Regex("^\\s*(`{3,}|~{3,})(.*)$")
    private val tableDivider = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    /** Parses at most [maxBlocks] rows; callers that need to know about truncation ask for one more. */
    fun parse(text: String, maxBlocks: Int = Int.MAX_VALUE): List<Block> {
        val lines = text.split("\n").map { it.removeSuffix("\r") }
        val out = ArrayList<Block>()
        var i = frontmatterEnd(lines)
        while (i < lines.size && out.size < maxBlocks) {
            val line = lines[i]
            val open = fence.find(line)
            when {
                line.isBlank() -> i++
                open != null && !open.groupValues[2].contains('`') -> {
                    val mark = open.groupValues[1]
                    val start = i++
                    val body = ArrayList<String>()
                    while (i < lines.size && !isClosingFence(lines[i], mark)) body += lines[i++]
                    i++
                    out += Block(BlockType.CODE, start, RichText(body.joinToString("\n")))
                }
                line.contains('|') && i + 1 < lines.size && lines[i + 1].contains('|') &&
                    tableDivider.matches(lines[i + 1]) -> {
                    val start = i
                    val rows = arrayListOf(cells(line))
                    i += 2
                    while (i < lines.size && lines[i].contains('|')) rows += cells(lines[i++])
                    out += Block(BlockType.TABLE, start, RichText(layoutTable(rows)))
                }
                else -> {
                    val block = singleLine(line, i)
                    val previous = out.lastOrNull()
                    val continues = previous != null && previous.type == block.type && i > 0 &&
                        (block.type == BlockType.PARAGRAPH || block.type == BlockType.QUOTE) &&
                        lines[i - 1].isNotBlank() && previous.level == block.level
                    if (continues) out[out.size - 1] = previous.copy(content = append(previous.content, block.content))
                    else out += block
                    i++
                }
            }
        }
        return out
    }

    private fun singleLine(line: String, index: Int): Block {
        fun block(type: BlockType, text: String, level: Int = 0, marker: String = "", checked: Boolean = false) =
            Block(type, index, inline(text), line, level, marker, checked)

        heading.find(line)?.let { return block(BlockType.HEADING, it.groupValues[2], it.groupValues[1].length) }
        if (rule.matches(line)) return Block(BlockType.RULE, index, RichText(""), line)
        task.find(line)?.let {
            return block(BlockType.TASK, it.groupValues[3], depth(it.groupValues[1]), checked = it.groupValues[2].isNotBlank())
        }
        bullet.find(line)?.let { return block(BlockType.BULLET, it.groupValues[2], depth(it.groupValues[1]), "•") }
        ordered.find(line)?.let {
            return block(BlockType.ORDERED, it.groupValues[3], depth(it.groupValues[1]), it.groupValues[2] + ".")
        }
        quote.find(line)?.let {
            val level = it.groupValues[1].count { c -> c == '>' }
            val body = it.groupValues[2]
            val title = callout.find(body) ?: return block(BlockType.QUOTE, body, level)
            val shown = title.groupValues[2].ifBlank { title.groupValues[1].replaceFirstChar(Char::uppercase) }
            return block(BlockType.QUOTE, "**$shown**", level)
        }
        return block(BlockType.PARAGRAPH, line.trim())
    }

    /** Index of the first line after YAML frontmatter, or 0 when there is none. */
    fun frontmatterEnd(lines: List<String>): Int {
        if (lines.firstOrNull()?.trimEnd() != "---") return 0
        for (i in 1 until lines.size) if (lines[i].trimEnd() == "---") return i + 1
        return 0
    }

    private fun isClosingFence(line: String, mark: String): Boolean {
        val t = line.trim()
        return t.length >= mark.length && t.all { it == mark[0] }
    }

    private fun depth(indent: String): Int {
        val columns = indent.length + 3 * indent.count { it == '\t' }
        return ((columns + 1) / 3).coerceAtMost(6)
    }

    private fun append(a: RichText, b: RichText): RichText {
        val offset = a.text.length + 1
        return RichText(
            a.text + "\n" + b.text,
            a.spans + b.spans.map { it.copy(start = it.start + offset, end = it.end + offset) },
        )
    }

    private fun cells(row: String): List<String> {
        val body = row.trim().removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
        return body.split(Regex("(?<!\\\\)\\|")).map { inline(it.trim().replace("\\|", "|")).text }
    }

    private fun layoutTable(rows: List<List<String>>): String {
        val columns = rows.maxOf { it.size }
        val widths = (0 until columns).map { c -> rows.maxOf { it.getOrElse(c) { "" }.length } }
        return rows.joinToString("\n") { row ->
            widths.mapIndexed { c, w -> row.getOrElse(c) { "" }.padEnd(w) }.joinToString("  ").trimEnd()
        }
    }

    fun inline(source: String): RichText = InlineParser(source).run()

    /** Text without any Markdown syntax, for previews. */
    fun plain(text: String, maxBlocks: Int = 6): String =
        parse(text, maxBlocks).filter { it.type != BlockType.RULE }
            .joinToString(" ") { it.content.text.replace('\n', ' ') }.trim()
}

private class InlineParser(private val s: String) {
    private val out = StringBuilder()
    private val spans = ArrayList<StyleSpan>()

    /** Delimiters known to have no closing partner further on, so hostile input stays linear-ish. */
    private val unclosed = HashSet<String>()

    fun run(): RichText {
        parse(0, s.length)
        return RichText(out.toString(), spans.sortedBy { it.start })
    }

    private fun parse(from: Int, to: Int) {
        var i = from
        while (i < to) {
            val next = step(i, to)
            if (next > i) i = next
            else out.append(s[i++])
        }
    }

    /** Consumes a construct at [i] and returns the index after it, or [i] if there is none. */
    private fun step(i: Int, to: Int): Int = when (s[i]) {
        '\\' -> if (i + 1 < to && !s[i + 1].isLetterOrDigit() && !s[i + 1].isWhitespace()) {
            out.append(s[i + 1])
            i + 2
        } else i
        '`' -> code(i, to)
        '!' -> if (s.startsWith("![", i) && i + 1 < to) link(i + 1, to) else i
        '[' -> link(i, to)
        '*', '_' -> emphasis(i, to)
        '~' -> pair(i, to, "~~", Style.STRIKE)
        '=' -> pair(i, to, "==", Style.HIGHLIGHT)
        '%' -> if (s.startsWith("%%", i)) find("%%", i + 2, to).let { if (it < 0) i else it + 2 } else i
        '<' -> autolink(i, to)
        'h' -> bareUrl(i, to)
        '#' -> tag(i, to)
        else -> i
    }

    private fun find(what: String, from: Int, to: Int): Int {
        val at = s.indexOf(what, from)
        return if (at < 0 || at + what.length > to) -1 else at
    }

    private inline fun styled(style: Style, target: String? = null, body: () -> Unit) {
        val start = out.length
        body()
        if (out.length > start) spans += StyleSpan(start, out.length, style, target)
    }

    private fun code(i: Int, to: Int): Int {
        val end = codeEnd(i, to)
        if (end < 0) {
            var n = i
            while (n < to && s[n] == '`') n++
            out.append(s, i, n)
            return n
        }
        var run = 0
        while (s[i + run] == '`') run++
        var body = s.substring(i + run, end - run)
        if (body.length > 2 && body.startsWith(" ") && body.endsWith(" ") && body.isNotBlank()) body = body.substring(1, body.length - 1)
        styled(Style.CODE) { out.append(body) }
        return end
    }

    /** Index after the code span opening at [i], or -1. */
    private fun codeEnd(i: Int, to: Int): Int {
        var run = 0
        while (i + run < to && s[i + run] == '`') run++
        val key = "`$run"
        if (key in unclosed) return -1
        var j = i + run
        while (j < to) {
            if (s[j] != '`') {
                j++
                continue
            }
            var close = 0
            while (j + close < to && s[j + close] == '`') close++
            if (close == run) return j + close
            j += close
        }
        if (to == s.length) unclosed += key
        return -1
    }

    private fun link(i: Int, to: Int): Int {
        if (s.startsWith("[[", i)) {
            val end = find("]]", i + 2, to)
            if (end < 0) return i
            val inner = s.substring(i + 2, end)
            val target = inner.substringBefore('|').trim()
            if (target.isEmpty() || inner.contains('[')) return i
            // Images can be given a width as their alias: ![[photo.png|200]]
            val alias = inner.substringAfter('|', "").trim().takeUnless { it.all(Char::isDigit) }
            styled(Style.WIKILINK, target) { out.append(alias ?: target) }
            return end + 2
        }
        val close = bracketEnd(i, to)
        if (close < 0 || close + 1 >= to || s[close + 1] != '(') return i
        var depth = 0
        var end = close + 1
        while (end < to) {
            if (s[end] == '(') depth++
            if (s[end] == ')' && --depth == 0) break
            end++
        }
        if (end >= to) return i
        val url = s.substring(close + 2, end).trim().replace(Regex("\\s+[\"'].*[\"']$"), "").removeSurrounding("<", ">")
        styled(Style.LINK, url) { if (close > i + 1) parse(i + 1, close) else out.append(url) }
        return end + 1
    }

    private fun bracketEnd(i: Int, to: Int): Int {
        if ("[" in unclosed) return -1
        var depth = 0
        var j = i
        while (j < to) {
            when (s[j]) {
                '\\' -> j++
                '[' -> depth++
                ']' -> if (--depth == 0) return j
            }
            j++
        }
        if (to == s.length) unclosed += "["
        return -1
    }

    private fun emphasis(i: Int, to: Int): Int {
        val c = s[i]
        var run = 0
        while (i + run < to && s[i + run] == c) run++
        if (c == '_' && i > 0 && s[i - 1].isLetterOrDigit()) return literal(i, run)
        if (run >= 3) {
            val three = c.toString().repeat(3)
            val end = closing(i, to, three)
            if (end >= 0) {
                styled(Style.BOLD) { styled(Style.ITALIC) { parse(i + 3, end) } }
                return end + 3
            }
        }
        if (run >= 2) {
            val end = closing(i, to, "$c$c")
            if (end >= 0) {
                styled(Style.BOLD) { parse(i + 2, end) }
                return end + 2
            }
        }
        val end = closing(i, to, c.toString())
        if (end < 0 || run >= 2) return literal(i, run)
        styled(Style.ITALIC) { parse(i + 1, end) }
        return end + 1
    }

    private fun literal(i: Int, count: Int): Int {
        out.append(s, i, i + count)
        return i + count
    }

    private fun pair(i: Int, to: Int, mark: String, style: Style): Int {
        if (!s.startsWith(mark, i)) return i
        val end = closing(i, to, mark)
        if (end < 0) return i
        styled(style) { parse(i + mark.length, end) }
        return end + mark.length
    }

    /** Index of the delimiter that closes the [mark] opening at [i], or -1. */
    private fun closing(i: Int, to: Int, mark: String): Int {
        val n = mark.length
        if (i + n >= to || s[i + n].isWhitespace() || mark in unclosed) return -1
        var j = i + n
        while (j < to) {
            when {
                s[j] == '\\' -> j += 2
                s[j] == '`' -> j = codeEnd(j, to).let { if (it < 0) j + 1 else it }
                s[j] == mark[0] -> {
                    var run = 0
                    while (j + run < to && s[j + run] == mark[0]) run++
                    val fits = if (n == 1) run % 2 == 1 else run >= n
                    val at = j + run - n
                    val wordInside = mark[0] == '_' && j + run < s.length && s[j + run].isLetterOrDigit()
                    if (fits && at > i + n - 1 && !s[j - 1].isWhitespace() && !wordInside && at >= i + n) return at
                    j += run
                }
                else -> j++
            }
        }
        if (to == s.length) unclosed += mark
        return -1
    }

    private fun autolink(i: Int, to: Int): Int {
        if (!s.startsWith("<http", i)) return i
        val end = find(">", i, to)
        if (end < 0 || s.substring(i, end).any(Char::isWhitespace)) return i
        val url = s.substring(i + 1, end)
        styled(Style.LINK, url) { out.append(url) }
        return end + 1
    }

    private fun bareUrl(i: Int, to: Int): Int {
        if (!s.startsWith("https://", i) && !s.startsWith("http://", i)) return i
        if (i > 0 && s[i - 1].isLetterOrDigit()) return i
        var end = i
        while (end < to && !s[end].isWhitespace() && s[end] !in "<>\"") end++
        while (end > i && s[end - 1] in ".,;:!?*_~'") end--
        if (s[end - 1] == ')' && s.substring(i, end).count { it == '(' } < s.substring(i, end).count { it == ')' }) end--
        val url = s.substring(i, end)
        styled(Style.LINK, url) { out.append(url) }
        return end
    }

    private fun tag(i: Int, to: Int): Int {
        if (i > 0 && !s[i - 1].isWhitespace()) return i
        var end = i + 1
        while (end < to && (s[end].isLetterOrDigit() || s[end] in "_-/")) end++
        val name = s.substring(i + 1, end)
        if (name.isEmpty() || name.all(Char::isDigit)) return i
        styled(Style.TAG, name) { out.append(s, i, end) }
        return end
    }
}
