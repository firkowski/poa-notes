package app.poa.ui

import android.graphics.Typeface
import android.text.Editable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import app.poa.core.Markdown

/**
 * Styles Markdown source as it is typed, leaving every character in place. Tasks and bullets are drawn
 * as [Marker]s; the text underneath stays `- [ ] ` or `- `.
 */
class MarkdownHighlighter(
    private val accent: Int,
    private val faint: Int,
    private val codeBackground: Int,
    private val makeBox: (checked: Boolean) -> TaskBox,
    private val makeBullet: () -> Bullet,
) {
    // Own subclasses, so that clearing never touches the keyboard's or the selection's spans.
    private interface Mine
    private class Text(style: Int) : StyleSpan(style), Mine
    private class Size(by: Float) : RelativeSizeSpan(by), Mine
    private class Tint(color: Int) : ForegroundColorSpan(color), Mine
    private class Fill(color: Int) : BackgroundColorSpan(color), Mine
    private class Mono : TypefaceSpan("monospace"), Mine
    private class Strike : StrikethroughSpan(), Mine

    /** Restyles the lines touched by a change from [start] to [end]. */
    fun highlight(text: Editable, start: Int = 0, end: Int = text.length) {
        val from = if (start <= 0) 0 else text.lastIndexOf('\n', start - 1) + 1
        val to = text.indexOf('\n', end.coerceAtMost(text.length)).let { if (it < 0) text.length else it }
        text.getSpans(from, to, Mine::class.java).forEach(text::removeSpan)
        // Swapping a marker makes its paragraph lay itself out again, so markers that still fit are kept.
        val markers = text.getSpans(from, to, Marker::class.java).associateByTo(HashMap()) { text.getSpanStart(it) }
        if (to - from <= MAX_CHARACTERS) highlightLines(text, from, to, markers)
        markers.values.forEach(text::removeSpan)
    }

    /** Takes the markers that are still right out of [markers]. */
    private fun highlightLines(text: Editable, from: Int, to: Int, markers: MutableMap<Int, Marker>) {
        var fenced = isFenced(text, from)
        var line = from
        while (line <= to) {
            val lineEnd = text.indexOf('\n', line).let { if (it < 0 || it > to) to else it }
            val content = text.subSequence(line, lineEnd).toString()
            val isFence = content.trimStart().let { it.startsWith("```") || it.startsWith("~~~") }
            if (fenced || isFence) {
                text.add(Mono(), line, lineEnd)
                text.add(Fill(codeBackground), line, lineEnd)
            } else {
                highlightLine(text, line, lineEnd, content, markers)
            }
            if (isFence) fenced = !fenced
            line = lineEnd + 1
        }
    }

    private fun isFenced(text: CharSequence, before: Int): Boolean =
        before > 0 && FENCE.findAll(text.subSequence(0, before)).count() % 2 == 1

    private fun highlightLine(text: Editable, start: Int, end: Int, line: String, markers: MutableMap<Int, Marker>) {
        HEADING.find(line)?.let {
            text.add(Text(Typeface.BOLD), start, end)
            text.add(Size(floatArrayOf(1.4f, 1.25f, 1.12f, 1.05f, 1f, 1f)[it.groupValues[1].length - 1]), start, end)
            text.add(Tint(faint), start, start + it.groupValues[1].length)
        }
        if (!Markdown.isRule(line)) MARKER.find(line)?.let { match ->
            val mark = match.groups[1]!!.range
            text.add(Tint(accent), start + mark.first, start + mark.last + 1)
            if (mark.first > 0) {
                val columns = Markdown.indentation(line)
                val old = markers[start]
                if ((old as? Indent)?.columns == columns && text.getSpanEnd(old) == start + mark.first) markers.remove(start)
                else text.add(Indent(columns), start, start + mark.first)
            }
            val box = match.groups[2]
            val numbered = line[mark.first].isDigit()
            if (box == null && numbered) return@let
            // Null for a plain bullet.
            val checked = box?.let { it.value[1] != ' ' }
            // A box stands in for the bullet too, but a number stays readable beside it.
            val markerStart = start + if (box != null && numbered) box.range.first else mark.first
            val markerEnd = start + match.range.last + 1
            val old = markers[markerStart]
            if (old != null && (old as? TaskBox)?.checked == checked && text.getSpanEnd(old) == markerEnd) markers.remove(markerStart)
            else text.add(if (checked == null) makeBullet() else makeBox(checked), markerStart, markerEnd)
            if (checked == true) {
                text.add(Tint(faint), markerEnd, end)
                text.add(Strike(), markerEnd, end)
            }
        }
        QUOTE.find(line)?.let { text.add(Tint(faint), start, end) }
        for ((pattern, make) in inline) for (match in pattern.findAll(line)) {
            for (span in make()) text.add(span, start + match.range.first, start + match.range.last + 1)
        }
    }

    private val inline: List<Pair<Regex, () -> List<Any>>> = listOf(
        Regex("(\\*\\*|__)(?=\\S)[^*_]+?(?<=\\S)\\1") to { listOf(Text(Typeface.BOLD)) },
        Regex("(?<![*\\w])\\*(?=[^\\s*])[^*]+?(?<=[^\\s*])\\*(?!\\*)|(?<![_\\w])_(?=[^\\s_])[^_]+?(?<=[^\\s_])_(?![_\\w])") to
            { listOf(Text(Typeface.ITALIC)) },
        Regex("~~(?=\\S)[^~]+?(?<=\\S)~~") to { listOf(Strike()) },
        Regex("==(?=\\S)[^=]+?(?<=\\S)==") to { listOf(Fill(0x55F5C542)) },
        Regex("`[^`]+`") to { listOf(Mono(), Fill(codeBackground)) },
        Regex("!?\\[\\[[^\\[\\]]+]]|\\[[^\\[\\]]*]\\([^()\\s]+\\)|https?://\\S+") to { listOf(Tint(accent)) },
        Regex("(?<!\\S)#(?=[\\w/-]*[^\\d\\s])[\\w/-]+") to { listOf(Tint(accent)) },
    )

    private fun Editable.add(span: Any, start: Int, end: Int) {
        if (end > start) setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private companion object {
        /** Beyond this, styling everything would make opening the note noticeably slow. */
        const val MAX_CHARACTERS = 60_000
        val HEADING = Regex("^ {0,3}(#{1,6})\\s")
        val MARKER = Regex("^\\s*((?:[-*+]|\\d+[.)])(?:\\s+(\\[.]))?)\\s")
        val QUOTE = Regex("^ {0,3}>")
        val FENCE = Regex("^\\s*(?:```|~~~)", RegexOption.MULTILINE)
    }
}
