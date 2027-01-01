package app.poa

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.poa.data.Loaded
import app.poa.data.Notes
import app.poa.data.Prefs
import app.poa.data.VaultUnavailableException
import app.poa.data.WidgetSettings
import app.poa.data.WidgetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class NotesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var vault: File

    @Before fun setUp() {
        vault = FakeStorage.install(temporary.root)
    }

    /** A fresh instance each time, as after the app was killed. */
    private fun notes(): Notes = Notes::class.java.getDeclaredConstructor(android.content.Context::class.java)
        .apply { isAccessible = true }.newInstance(context)

    private fun file(path: String, text: String? = null) = File(vault, path).apply {
        if (text != null) {
            parentFile!!.mkdirs()
            writeText(text)
        }
    }

    @Test fun `lists notes but not obsidian or syncthing internals`() {
        listOf("a.md", "x/b.md", "x/y/c.md", ".obsidian/z.md", ".trash/t.md", ".stversions/a.md", "p.png", ".syncthing.a.md.tmp")
            .forEach { file(it, "text") }
        val listing = notes().list()
        assertEquals(setOf("a.md", "x/b.md", "x/y/c.md"), listing.notes.map { it.path }.toSet())
        assertEquals(setOf("x", "x/y"), listing.folders.toSet())
    }

    @Test fun `saving with nothing changed leaves the file alone`() {
        val file = file("a.md", "one\r\ntwo\r\n").apply { setLastModified(1_000_000) }
        val text = (notes().load("a.md") as Loaded.Note).text
        notes().sync("a.md", text, text)
        assertEquals(1_000_000, file.lastModified())
    }

    @Test fun `saving keeps windows line endings`() {
        file("a.md", "one\r\ntwo\r\n")
        notes().sync("a.md", "one\ntwo\n", "one\ntwo\nthree\n")
        assertEquals("one\r\ntwo\r\nthree\r\n", file("a.md").readText())
    }

    @Test fun `a change arriving right after a save is noticed`() {
        file("a.md", "one\n")
        val notes = notes()
        // Called once the file is written, before sync looks at its date and size.
        notes.onChanged = { file("a.md", "one\ntwo\nfrom laptop\n") }
        val saved = notes.sync("a.md", "one\n", "one\ntwo\n")
        assertEquals("one\ntwo\n", saved.text)
        assertNull("the date and size belong to text the editor hasn't seen", saved.stat)
        notes.onChanged = {}
        assertEquals("one\ntwo\nfrom laptop\n", notes.sync("a.md", saved.text, saved.text).text)
    }

    @Test fun `edits from the laptop are merged in`() {
        file("a.md", "- milk\n- eggs\n- tea\n")
        val saved = notes().sync("a.md", "- milk\n- eggs\n", "- oat milk\n- eggs\n")
        assertEquals("- oat milk\n- eggs\n- tea\n", saved.text)
        assertEquals(saved.text, file("a.md").readText())
        assertNull(saved.conflictCopy)
    }

    @Test fun `clashing edits keep both versions`() {
        file("x/a.md", "laptop")
        val saved = notes().sync("x/a.md", "base", "phone")
        assertEquals("phone", file("x/a.md").readText())
        assertTrue(saved.conflictCopy!!.startsWith("x/a (conflict "))
        assertEquals("laptop", file(saved.conflictCopy).readText())
    }

    @Test fun `a deleted note is reported, or restored when there are unsaved edits`() {
        assertTrue(notes().sync("a.md", "old", "old").gone)
        assertFalse(file("a.md").exists())
        notes().sync("a.md", "old", "new")
        assertEquals("new", file("a.md").readText())
    }

    @Test fun `an unreachable folder is never mistaken for a deleted note`() {
        file("a.md", "text")
        vault.renameTo(File(temporary.root, "Documents/Moved"))
        assertThrows(VaultUnavailableException::class.java) { notes().load("a.md") }
        assertThrows(VaultUnavailableException::class.java) { notes().sync("a.md", "text", "text") }
        assertThrows(VaultUnavailableException::class.java) { notes().list() }
    }

    @Test fun `binary files are refused and untouched`() {
        val bytes = byteArrayOf(1, 0xE9.toByte(), 2)
        file("a.md").writeBytes(bytes)
        assertEquals(Loaded.NotText, notes().load("a.md"))
        assertThrows(IOException::class.java) { notes().sync("a.md", "", "x") }
        assertTrue(bytes.contentEquals(file("a.md").readBytes()))
    }

    @Test fun `a write cut off halfway is finished on the next start`() {
        file("a.md", "original text")
        FakeStorage.failWrites = {
            it.writeText("new te")
            throw IOException("killed")
        }
        assertThrows(IOException::class.java) { notes().sync("a.md", "original text", "new text, complete") }
        FakeStorage.failWrites = null
        assertEquals("new text, complete", (notes().load("a.md") as Loaded.Note).text)
    }

    @Test fun `an old interrupted write never replaces newer text`() {
        file("a.md", "original")
        FakeStorage.failWrites = { throw IOException("killed") }
        assertThrows(IOException::class.java) { notes().sync("a.md", "original", "mine") }
        FakeStorage.failWrites = null
        file("a.md", "newer from laptop")
        assertEquals("newer from laptop", (notes().load("a.md") as Loaded.Note).text)
        assertEquals("mine", vault.listFiles()!!.single { it.name.contains("recovered") }.readText())
    }

    @Test fun `creating never overwrites`() {
        assertEquals("Todo.md", notes().create("", "Todo", "1"))
        assertEquals("todo 2.md", notes().create("", "todo", "2"))
        assertEquals("new/deep/Todo.md", notes().create("new/deep", "Todo", "3"))
        assertEquals("1", file("Todo.md").readText())
    }

    @Test fun `renaming takes widgets along and handles case changes`() {
        file("x/todo.md", "t")
        file("x/other.md", "o")
        WidgetStore(context)[7] = WidgetSettings(path = "x/todo.md")
        assertNull(notes().rename("x/todo.md", "Other"))
        assertEquals("x/Todo.md", notes().rename("x/todo.md", "Todo"))
        assertEquals("x/Todo.md", WidgetStore(context)[7]!!.path)
        assertEquals("t", file("x/Todo.md").readText())
    }

    @Test fun `deleting moves to trash`() {
        file("x/a.md", "1")
        file(".trash/a.md", "0")
        notes().trash("x/a.md")
        assertFalse(file("x/a.md").exists())
        assertEquals("0", file(".trash/a.md").readText())
        assertEquals("1", file(".trash/a 2.md").readText())
    }

    @Test fun `the reading mode follows a note`() {
        file("a.md", "1")
        file("b.md", "2")
        val prefs = Prefs(context)
        prefs.setReading("a.md", true)
        notes().rename("a.md", "A")
        assertEquals(listOf(false, true, false), listOf("a.md", "A.md", "b.md").map(prefs::isReading))
        notes().rename("A.md", "A")
        assertTrue(prefs.isReading("A.md"))
        assertNull(notes().rename("A.md", "b"))
        assertTrue(prefs.isReading("A.md"))
        notes().trash("A.md")
        assertFalse(prefs.isReading("A.md"))
    }

    @Test fun `ticking from a stale widget does nothing`() {
        file("a.md", "- [ ] one\n- [x] two")
        assertFalse(notes().toggleTask("a.md", 1, "- [ ] two"))
        assertTrue(notes().toggleTask("a.md", 0, "- [ ] one"))
        assertEquals("- [x] one\n- [x] two", file("a.md").readText())
        assertFalse(notes().toggleTask("gone.md", 0, "- [ ] one"))
    }

    @Test fun `adding from a widget keeps what is there`() {
        file("a.md", "- [ ] one\r\n- [x] two\r\n")
        assertTrue(notes().addTask("a.md", "new"))
        assertEquals("- [ ] one\r\n- [ ] new\r\n- [x] two\r\n", file("a.md").readText())
        assertFalse(notes().addTask("gone.md", "new"))
        assertFalse(file("gone.md").exists())
    }

    @Test fun `search looks at titles and text`() {
        file("Garden.md", "tomatoes")
        file("x/Food.md", "Buy tomatoes\nfor the garden")
        val notes = notes()
        val files = notes.list().notes
        assertEquals(listOf("Garden.md", "x/Food.md"), notes.search("garden", files) { true }.map { it.file.path })
        assertEquals(listOf("x/Food.md"), notes.search("BUY garden", files) { true }.map { it.file.path })
    }
}
