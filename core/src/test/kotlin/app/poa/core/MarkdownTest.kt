package app.poa.core

import app.poa.core.BlockType.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MarkdownTest {
    /** Renders styles as tags so expectations are readable. */
    private fun show(source: String): String {
        val rich = Markdown.inline(source)
        val sb = StringBuilder()
        for (i in 0..rich.text.length) {
            rich.spans.filter { it.end == i }.sortedByDescending { it.start }.forEach { sb.append("</${it.style.name[0]}>") }
            rich.spans.filter { it.start == i }.sortedByDescending { it.end }.forEach { sb.append("<${it.style.name[0]}>") }
            if (i < rich.text.length) sb.append(rich.text[i])
        }
        return sb.toString()
    }

    @Test fun `inline styles`() {
        assertEquals("a <B>b</B> <I>c</I> <I>d</I> <S>e</S> <H>f</H> <C>g*h*</C>", show("a **b** *c* _d_ ~~e~~ ==f== `g*h*`"))
        assertEquals("<I>a <B>b</B> c</I>", show("*a **b** c*"))
        assertEquals("<B>a <I>b</I></B>", show("**a *b***"))
        assertEquals(setOf(StyleSpan(0, 1, Style.BOLD), StyleSpan(0, 1, Style.ITALIC)), Markdown.inline("***x***").spans.toSet())
        assertEquals("snake_case_name 2 * 3 * 4 ** x", show("snake_case_name 2 * 3 * 4 ** x"))
        assertEquals("*not* `", show("\\*not\\* `"))
        assertEquals("a  b", show("a %%hidden%% b"))
    }

    @Test fun `links and tags`() {
        assertEquals(
            listOf(StyleSpan(4, 8, Style.LINK, "https://x.org/a_(b)"), StyleSpan(9, 14, Style.WIKILINK, "Note#H")),
            Markdown.inline("see [site](https://x.org/a_(b)) [[Note#H|alias]]").spans,
        )
        assertEquals("<L>https://a.b/c_d</L>.", show("https://a.b/c_d."))
        assertEquals("<T>#work/now</T> a#b #1", show("#work/now a#b #1"))
        assertEquals("[ not a link ] (x)", show("[ not a link ] (x)"))
        assertEquals("<W>pic.png</W>", show("![[pic.png|200]]"))
        assertEquals("<L>alt</L>", show("![alt](url)"))
        assertEquals("wow![ really", show("wow![ really"))
    }

    @Test fun blocks() {
        val text = """
            ---
            tags: [x]
            ---
            # Title
            para one
            para two

            - [ ] open
              - [x] done
            - dot
            3. three
            > [!tip] Hint
            > body
            ***
            ```kotlin
            - [ ] not a task
            ```
            | a | b |
            |---|:-:|
            | 1 | **22** |
        """.trimIndent()
        val blocks = Markdown.parse(text)
        assertEquals(listOf(HEADING, PARAGRAPH, TASK, TASK, BULLET, ORDERED, QUOTE, RULE, CODE, TABLE), blocks.map { it.type })
        assertEquals("para one\npara two", blocks[1].content.text)
        assertEquals(listOf(7, 8), blocks.filter { it.type == TASK }.map { it.line })
        assertEquals(listOf(0 to false, 1 to true), blocks.filter { it.type == TASK }.map { it.level to it.checked })
        assertEquals("  - [x] done", blocks[3].source)
        assertEquals("Hint\nbody", blocks[6].content.text)
        assertEquals("- [ ] not a task", blocks[8].content.text)
        assertEquals("a  b\n1  22", blocks[9].content.text)
    }

    @Test fun `nesting follows the items above, however they are indented`() {
        fun levels(text: String) = Markdown.parse(text).map { it.level }
        for (unit in listOf("  ", "   ", "    ", "\t"))
            assertEquals(listOf(0, 1, 2, 3, 1, 0), levels("- a\n$unit- b\n$unit$unit- [ ] c\n$unit$unit$unit- d\n${unit}1. e\n- f"))
        assertEquals(listOf(0, 1, 1, 0), levels("- a\n   - b\n  - c\n- d"))
    }

    @Test fun `task lines always map back to the file`() {
        val text = "---\nx: 1\n---\r\n\n- [ ] a\n\n1. [x] b\n\t- [ ] c"
        val lines = text.split("\n")
        Markdown.parse(text).filter { it.type == TASK }.also { assertEquals(3, it.size) }
            .forEach { assertEquals(lines[it.line], it.source) }
    }

    @Test fun `unterminated constructs do not swallow the note`() {
        assertEquals(1, Markdown.parse("---\nno end").count { it.type == RULE })
        assertEquals("a\nb", Markdown.parse("```\na\nb").single().content.text)
        assertEquals("", Markdown.parse("- [ ]").single().content.text)
        assertTrue(Markdown.parse("").isEmpty())
    }

    @Test fun `a stray bracket does not break later links`() {
        for (text in listOf("[ see [docs](https://x)", "[a](b [docs](https://x)", "( [docs](https://x)"))
            assertEquals(text, "https://x", Markdown.inline(text).spans.single { it.style == Style.LINK }.target)
        assertEquals("a (b) c", Markdown.inline("[a (b) c](x(y)z)").text)
    }

    @Test fun `dividers`() {
        for (line in listOf("---", "***", "___", "- - -", "   * * *  ", "-----")) assertTrue(line, Markdown.isRule(line))
        for (line in listOf("", " ", "--", "- -", "-*-", "    ---", "\t---", "--- a", "+++")) assertTrue(line, !Markdown.isRule(line))
    }

    @Test fun `random and hostile input neither crashes nor hangs`() {
        val random = Random(3)
        val alphabet = "ab *_~=`[]()!#|\\%<>-\n\thttps://x"
        repeat(20000) {
            val s = String(CharArray(random.nextInt(60)) { alphabet[random.nextInt(alphabet.length)] })
            Markdown.parse(s).forEach { b -> b.content.spans.forEach { assertTrue(it.start < it.end && it.end <= b.content.text.length) } }
        }
        val start = System.nanoTime()
        listOf("*a ", "[", "`a``b", "**a", "_a *b ", "[a](", "==a ", "![[", "~~a", "%%", "***a ",
            "[a](b", "[[a[", "<http", "- ", "* ", "_ ", "> ", "=", "a~~", "|-", "|-|\n").forEach { Markdown.parse(it.repeat(20000)) }
        Markdown.parse("|a|\n" + "|-".repeat(20000))
        Markdown.parse("[".repeat(20000) + "](x)".repeat(20000))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 5000)
    }
}
