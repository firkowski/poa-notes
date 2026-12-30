package app.poa.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteFilesTest {
    @Test fun `every file round-trips byte for byte`() {
        listOf("", "a", "a\n", "a\r\nb\r\n", "a\r\nb\nc", "\uFEFFa\r\n", "\uFEFF", "é 🌊\n", "a\rb").forEach {
            val bytes = it.toByteArray()
            assertArrayEquals(it, bytes, NoteText.decode(bytes)!!.encode())
        }
    }

    @Test fun `windows line endings are hidden from the editor and restored`() {
        val note = NoteText.decode("a\r\nb\r\n".toByteArray())!!
        assertEquals("a\nb\n", note.text)
        assertEquals("a\r\nb\r\nc\r\n", String(note.encode("a\nb\nc\n")))
    }

    @Test fun `non utf-8 is refused`() = assertNull(NoteText.decode(byteArrayOf(0x61, 0xE9.toByte(), 0x62)))

    @Test fun `titles become safe file names`() {
        assertEquals("AC DC live?".replace("?", ""), NoteNames.sanitize("AC/DC: live?"))
        assertEquals("hidden", NoteNames.sanitize("..hidden. "))
        assertEquals("a b", NoteNames.sanitize("a\n[[b]]#^|"))
        assertNull(NoteNames.sanitize(" /?* "))
        assertTrue(NoteNames.sanitize("🌊".repeat(200))!!.toByteArray().size <= 180)
        assertFalse(NoteNames.sanitize("🌊".repeat(200))!!.last().isHighSurrogate())
    }

    @Test fun `names are made unique ignoring case`() {
        assertEquals("Todo", NoteNames.unique("Todo", listOf("x.md")))
        assertEquals("Todo 3", NoteNames.unique("Todo", listOf("todo.md", "TODO 2.md")))
    }

    @Test fun `syncthing and obsidian files are recognised`() {
        assertTrue(NoteNames.isNote("a.MD"))
        assertFalse(NoteNames.isNote(".syncthing.a.md.tmp"))
        assertFalse(NoteNames.isNote("a.png"))
        assertTrue(NoteNames.isSyncConflict("a.sync-conflict-20260102-030405-ABCDEF7.md"))
        assertEquals("a", NoteNames.title("x/a.sync-conflict-20260102-030405-ABCDEF7.md"))
    }

    @Test fun `wikilinks resolve like in obsidian`() {
        val all = listOf("a.md", "x/b.md", "y/b.md", "y/z/c.md")
        assertEquals("a.md", NoteNames.resolveLink("A", "x/b.md", all))
        assertEquals("y/b.md", NoteNames.resolveLink("b", "y/q.md", all))
        assertEquals("y/z/c.md", NoteNames.resolveLink("c#Heading", "a.md", all))
        assertEquals("x/b.md", NoteNames.resolveLink("x/b", "y/q.md", all))
        assertNull(NoteNames.resolveLink("nope", "a.md", all))
    }

    @Test fun `fossify export becomes markdown`() {
        val json = """[
          {"id":1,"title":"General","value":"hello\nworld","type":"TYPE_TEXT","path":"","protectionType":-1,"protectionHash":""},
          {"id":2,"title":"Shop","value":"[{\"id\":0,\"dateCreated\":1,\"title\":\"Milk\",\"isDone\":true},{\"id\":1,\"title\":\"Eggs\",\"isDone\":false}]","type":"TYPE_CHECKLIST","path":"","protectionType":-1,"protectionHash":""},
          {"id":3,"title":"Secret","value":"x","type":"TYPE_TEXT","path":"","protectionType":1,"protectionHash":"ab"},
          {"id":4,"title":"Linked","value":"","type":"TYPE_TEXT","path":"content://x","protectionType":-1,"protectionHash":""}]"""
        val result = FossifyImport.parse(json)!!
        assertEquals(listOf(ImportedNote("General", "hello\nworld"), ImportedNote("Shop", "- [x] Milk\n- [ ] Eggs\n")), result.notes)
        assertEquals(1, result.locked)
        assertEquals(1, result.linkedFiles)
        assertNull(FossifyImport.parse("not json"))
        assertNull(FossifyImport.parse("{}"))
    }
}
