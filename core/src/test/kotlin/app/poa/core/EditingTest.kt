package app.poa.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditingTest {
    /** `|` marks the cursor, just after the freshly typed line break. */
    private fun enter(marked: String): String? {
        val cursor = marked.indexOf('|')
        val text = marked.replace("|", "")
        val edit = Editing.continueList(text, cursor) ?: return null
        return edit.applyTo(text).let { it.substring(0, edit.selectionStart) + "|" + it.substring(edit.selectionStart) }
    }

    @Test fun `enter continues lists`() {
        assertEquals("- [x] a\n- [ ] |", enter("- [x] a\n|"))
        assertEquals("  * a\n  * |\nz", enter("  * a\n|\nz"))
        assertEquals("9. a\n10. |", enter("9. a\n|"))
        assertEquals("> q\n> |", enter("> q\n|"))
        assertNull(enter("plain\n|"))
        assertNull(enter("\n|"))
    }

    @Test fun `enter on an empty item ends the list`() {
        assertEquals("- a\n|", enter("- a\n- \n|"))
        assertEquals("- [ ] a\n|", enter("- [ ] a\n- [ ] \n|"))
    }

    @Test fun `wrap toggles`() {
        val on = Editing.toggleWrap("a word b", 2, 6, "**")
        assertEquals("a **word** b", on.applyTo("a word b"))
        val off = Editing.toggleWrap("a **word** b", on.selectionStart, on.selectionEnd, "**")
        assertEquals("a word b", off.applyTo("a **word** b"))
        assertEquals(2 to 6, off.selectionStart to off.selectionEnd)
    }

    private fun tasks(s: String) = Editing.toggleTasks(s, 0, s.length).applyTo(s)

    @Test fun `task button cycles`() {
        assertEquals("- [ ] a", tasks("a"))
        assertEquals("  - [ ] a", tasks("  - a"))
        assertEquals("- [x] a", tasks("- [ ] a"))
        assertEquals("- [ ] a", tasks("- [x] a"))
        assertEquals("- [ ] a\n\n- [ ] b", tasks("a\n\nb"))
        assertEquals("- [ ] ", tasks(""))
        assertEquals("a", Editing.toggleBullets("- [ ] a", 0, 0).applyTo("- [ ] a"))
        assertEquals("# a", Editing.cycleHeading("a", 1, 1).applyTo("a"))
        assertEquals("a", Editing.cycleHeading("### a", 1, 1).applyTo("### a"))
    }

    @Test fun `cursor stays put when lines get a prefix`() {
        val edit = Editing.toggleTasks("x\nabc\ny", 3, 3)
        assertEquals("x\n- [ ] abc\ny", edit.applyTo("x\nabc\ny"))
        assertEquals("x\n- [ ] a".length, edit.selectionStart)
    }

    @Test fun `widget tick finds a line that moved`() {
        assertEquals("new\n- [x] a\n- [ ] b", Editing.toggleTaskLine("new\n- [ ] a\n- [ ] b", 0, "- [ ] a"))
        assertEquals("- [ ] a\n- [x] a", Editing.toggleTaskLine("- [ ] a\n- [ ] a", 1, "- [ ] a"))
        assertEquals("- [ ] a", Editing.toggleTaskLine("- [x] a", 0, "- [x] a"))
        assertNull(Editing.toggleTaskLine("- [x] a", 0, "- [ ] a"))
        assertNull(Editing.toggleTaskLine("a", 0, "a"))
    }

    /** The same cases as in the desktop app, so that both put a new item in the same place. */
    @Test fun `new tasks go below the last open one`() {
        fun add(text: String) = Editing.addTask(text, "new")
        assertEquals("- [ ] a\n- [ ] b\n- [ ] new\n", add("- [ ] a\n- [ ] b\n"))
        assertEquals("- [ ] a\n- [ ] new", add("- [ ] a"))
        assertEquals("- [ ] a\n- [ ] new\n\n## Done\n- [x] b\n", add("- [ ] a\n\n## Done\n- [x] b\n"))
        assertEquals("- [x] a\n- [x] b\n- [ ] new\nend", add("- [x] a\n- [x] b\nend"))
        assertEquals("- [ ] party\n  - [ ] cake\n  note\n- [ ] new\n- [x] b", add("- [ ] party\n  - [ ] cake\n  note\n- [x] b"))
    }

    @Test fun `new tasks look like the others`() {
        assertEquals("* [ ] a\n* [ ] new", Editing.addTask("* [ ] a", "new"))
        assertEquals("1. [ ] a\n2. [ ] new", Editing.addTask("1. [ ] a", "new"))
        assertEquals("- [ ] a\r\n- [ ] new\r\nb\n", Editing.addTask("- [ ] a\r\nb\n", "new"))
    }

    @Test fun `new tasks in a note without any`() {
        assertEquals("- [ ] new\n", Editing.addTask("", "new"))
        assertEquals("text\n- [ ] new\n", Editing.addTask("text", "new"))
        assertEquals("```\n- [ ] code\n```\n- [ ] new\n", Editing.addTask("```\n- [ ] code\n```\n", "new"))
        assertNull(Editing.addTask("a", " \n "))
        assertEquals("- [ ] two lines\n", Editing.addTask("", " two\nlines "))
    }

    @Test fun `diff is minimal and keeps the cursor on its text`() {
        assertNull(Editing.diff("a", "a", 0))
        val edit = Editing.diff("one\ntwo\nthree", "zero\none\ntwo\nthree", 5)!!
        assertEquals("zero\none\ntwo\nthree", edit.applyTo("one\ntwo\nthree"))
        assertEquals(10, edit.selectionStart)
        val same = Editing.diff("aaa", "aa", 3)!!
        assertEquals("aa", same.applyTo("aaa"))
    }
}
