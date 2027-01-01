package app.poa

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.poa.data.Prefs
import app.poa.data.WidgetSettings
import app.poa.data.WidgetStore
import app.poa.ui.EditorActivity
import app.poa.ui.MainActivity
import app.poa.ui.SettingsActivity
import app.poa.ui.Bullet
import app.poa.ui.TaskBox
import app.poa.widget.AddItemActivity
import app.poa.widget.NoteWidget
import app.poa.widget.WidgetClickActivity
import app.poa.widget.WidgetConfigActivity
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** Opens the real screens. Pictures of them land in app/build/screens. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class ScreensTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var vault: File

    @Before fun setUp() {
        vault = FakeStorage.install(temporary.root)
        File(vault, "Lists").mkdirs()
        File(vault, "Lists/Shopping.md").writeText(SHOPPING)
        File(vault, "Ideas.md").writeText("# Ideas\nSome *thoughts*")
        File(vault, "Ideas.sync-conflict-20260102-030405-ABCDEF7.md").writeText("# Other ideas")
    }

    private fun settle(done: () -> Boolean = { false }) {
        repeat(40) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(25)
        }
    }

    private inline fun <reified T : Activity> open(intent: Intent, name: String, noinline ready: (T) -> Boolean): T {
        val activity = Robolectric.buildActivity(T::class.java, intent).setup().get()
        settle { ready(activity) }
        shadowOf(Looper.getMainLooper()).idle()
        picture(activity).let { bitmap ->
            val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return activity
    }

    private fun picture(activity: Activity): Bitmap {
        val view = activity.window.decorView
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    private fun shoot(mode: String) {
        val reading = EditorActivity.intent(context, "Lists/Shopping.md")
        open<MainActivity>(Intent(), "$mode-list") {
            it.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.list).childCount >= 3
        }
        Prefs(context).setReading("Lists/Shopping.md", false)
        open<EditorActivity>(reading, "$mode-edit") { it.findViewById<EditText>(R.id.editor).length() > 0 }
        Prefs(context).setReading("Lists/Shopping.md", true)
        open<EditorActivity>(reading, "$mode-read") { it.findViewById<View>(R.id.reader).visibility == View.VISIBLE }
        open<SettingsActivity>(Intent(), "$mode-settings") { true }
    }

    private fun corner(name: String) = android.graphics.BitmapFactory.decodeFile("build/screens/$name.png").getPixel(4, 700)

    private fun setUpWidget(name: String): WidgetConfigActivity {
        val manager = AppWidgetManager.getInstance(context)
        val info = AppWidgetProviderInfo().apply {
            provider = ComponentName(context, NoteWidget::class.java)
        }
        ReflectionHelpers.setField(
            info, "providerInfo",
            ActivityInfo().apply {
                applicationInfo = context.applicationInfo
                packageName = context.packageName
            },
        )
        shadowOf(manager).addBoundWidget(WIDGET, info)
        WidgetStore(context)[WIDGET] = WidgetSettings(path = "Lists/Shopping.md", opacity = 60)
        return open(WidgetConfigActivity.intent(context, WIDGET), name) {
            it.findViewById<TextView>(R.id.note).text == "Shopping"
        }
    }

    @Test fun `every note remembers its own mode`() {
        fun isReading(note: String, switch: Boolean = false, new: Boolean = false): Boolean {
            val activity = open<EditorActivity>(EditorActivity.intent(context, note, edit = new), "mode") {
                it.findViewById<EditText>(R.id.editor).length() > 0
            }
            if (switch) activity.findViewById<Toolbar>(R.id.toolbar).menu.performIdentifierAction(R.id.mode, 0)
            return activity.findViewById<View>(R.id.reader).visibility == View.VISIBLE
        }
        assertEquals(false, isReading("Ideas.md"))
        assertEquals(true, isReading("Ideas.md", switch = true))
        assertEquals(true, isReading("Ideas.md"))
        assertEquals(false, isReading("Lists/Shopping.md"))
        assertEquals(false, isReading("Ideas.md", switch = true))
        assertEquals(false, isReading("Ideas.md"))

        Prefs(context).setReading("Ideas.md", true)
        assertEquals("a new note is for writing", false, isReading("Ideas.md", new = true))
        assertEquals(false, isReading("Ideas.md"))
    }

    @Test fun `a note opened from the widget has the list behind it`() {
        val tap = Intent(context, WidgetClickActivity::class.java).putExtra(WidgetClickActivity.EXTRA_PATH, "Ideas.md")
        assertTrue(Robolectric.buildActivity(WidgetClickActivity::class.java, tap).create().get().isFinishing)
        val started = generateSequence { shadowOf(context as Application).nextStartedActivity }.toList()
        // Android puts the last one on top, and Robolectric hands out the latest first.
        val (list, note) = EditorActivity.fromWidget(context, "Ideas.md")
        assertEquals(listOf(note, list).map { it.component }, started.map { it.component })
        assertEquals(MainActivity::class.java.name, list.component!!.className)
        assertEquals(EditorActivity::class.java.name, note.component!!.className)
        // Only if this is the same as what the icon sends does the icon return to where one was instead of adding another list.
        assertTrue(list.filterEquals(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.setPackage(null)))
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, list.flags)
        // A flag of its own could put the note in a task without the list.
        assertEquals(0, note.flags)

        val editor = open<EditorActivity>(note, "from-widget") { it.findViewById<EditText>(R.id.editor).length() > 0 }
        assertEquals(File(vault, "Ideas.md").readText(), editor.findViewById<EditText>(R.id.editor).text.toString())
    }

    /** The open dialog for adding an item to the shopping list, with the text field in it. */
    private fun addItem(): Triple<AddItemActivity, AlertDialog, EditText> {
        val activity = open<AddItemActivity>(AddItemActivity.intent(context, WIDGET, "Lists/Shopping.md"), "add-item") { true }
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        return Triple(activity, dialog, dialog.findViewById(R.id.input)!!)
    }

    @Test fun `adding an item from the widget closes the dialog`() {
        val note = File(vault, "Lists/Shopping.md").apply { writeText("- [ ] milk\n- [x] tea\n") }
        fun add(title: String, press: (AlertDialog, EditText) -> Unit) {
            val (activity, dialog, input) = addItem()
            press(dialog, input)
            assertTrue("nothing to add yet", dialog.isShowing)
            input.setText(title)
            press(dialog, input)
            // Impatience must not add it twice.
            press(dialog, input)
            settle { activity.isFinishing }
            assertEquals(false, dialog.isShowing)
            assertTrue(activity.isFinishing)
        }
        add("eggs") { _, input -> input.onEditorAction(EditorInfo.IME_ACTION_DONE) }
        add("bread") { dialog, _ -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
        assertEquals("- [ ] milk\n- [ ] eggs\n- [ ] bread\n- [x] tea\n", note.readText())
    }

    @Test fun `an item that can't be added stays in the dialog`() {
        val note = File(vault, "Lists/Shopping.md").apply { delete() }
        val (activity, dialog, input) = addItem()
        val layout = dialog.findViewById<TextInputLayout>(R.id.input_layout)!!
        input.setText("jam")
        input.onEditorAction(EditorInfo.IME_ACTION_DONE)
        settle { layout.error != null }
        assertEquals(context.getString(R.string.widget_note_missing), layout.error)
        assertEquals("jam", input.text.toString())
        assertTrue(dialog.isShowing)

        note.writeText("")
        input.onEditorAction(EditorInfo.IME_ACTION_DONE)
        settle { activity.isFinishing }
        assertEquals("- [ ] jam\n", note.readText())
        assertTrue(activity.isFinishing)
    }

    @Suppress("DEPRECATION")
    @Test fun `the keyboard opens along with the dialog for an item`() {
        Robolectric.buildActivity(AddItemActivity::class.java, AddItemActivity.intent(context, WIDGET, "Ideas.md")).create()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.findViewById<EditText>(R.id.input)!!.isFocused)
        // What Android goes by once the dialog has focus. It sets the last flag only while a dialog is being
        // shown, and changing the window after that loses it, and with it the keyboard.
        val shown = dialog.window!!.decorView.parent
        val mode = ReflectionHelpers.getField<LayoutParams>(shown, "mWindowAttributes").softInputMode
        assertEquals(LayoutParams.SOFT_INPUT_STATE_VISIBLE, mode and LayoutParams.SOFT_INPUT_MASK_STATE)
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_RESIZE, mode and LayoutParams.SOFT_INPUT_MASK_ADJUST)
        assertNotEquals(0, mode and LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION)
    }

    @Test fun `an item being typed survives turning the phone`() {
        val controller = Robolectric.buildActivity(AddItemActivity::class.java, AddItemActivity.intent(context, WIDGET, "Ideas.md")).setup()
        (ShadowDialog.getLatestDialog() as AlertDialog).findViewById<EditText>(R.id.input)!!.setText("half")
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(false, controller.get().isFinishing)
        assertEquals("half", (ShadowDialog.getLatestDialog() as AlertDialog).findViewById<EditText>(R.id.input)!!.text.toString())
    }

    @Test fun `customizing a widget`() {
        val activity = setUpWidget("light-widget")
        activity.findViewById<Slider>(R.id.opacity).value = 25f
        activity.findViewById<View>(R.id.align_center).performClick()
        activity.findViewById<View>(R.id.show_add).performClick()
        activity.findViewById<View>(R.id.background).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.findViewById<EditText>(R.id.hex)!!.setText("FF8800")
        assertEquals(1f, dialog.findViewById<Slider>(R.id.brightness)!!.value)
        dialog.findViewById<ViewGroup>(R.id.swatches)!!.getChildAt(0).performClick()
        assertEquals("000000", dialog.findViewById<EditText>(R.id.hex)!!.text.toString())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        activity.findViewById<View>(R.id.save).performClick()

        val saved = WidgetStore(context)[WIDGET]!!
        assertEquals(Color.BLACK, saved.background)
        assertEquals(25, saved.opacity)
        assertEquals(WidgetSettings.Align.CENTER, saved.align)
        assertEquals(false, saved.showAdd)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
    }

    @Test fun `customizing a widget in pitch black`() {
        RuntimeEnvironment.setQualifiers("+night")
        Prefs(context).pitchBlack = true
        setUpWidget("black-widget")
    }

    @Test fun light() = shoot("light")

    @Test fun `dark is gray unless pitch black is on`() {
        RuntimeEnvironment.setQualifiers("+night")
        shoot("dark")
        assertNotEquals(Color.BLACK, corner("dark-list"))
        Prefs(context).pitchBlack = true
        shoot("black")
        for (screen in listOf("list", "edit", "read", "settings")) assertEquals(screen, Color.BLACK, corner("black-$screen"))
    }

    @Test fun `typing is saved and the list continues itself`() {
        val activity = open<EditorActivity>(EditorActivity.intent(context, "Ideas.md", edit = true), "typing") {
            it.findViewById<EditText>(R.id.editor).length() > 0
        }
        val editor = activity.findViewById<EditText>(R.id.editor)
        editor.append("\n- [ ] one")
        editor.append("\n")
        editor.append("two")
        val expected = "# Ideas\nSome *thoughts*\n- [ ] one\n- [ ] two"
        assertEquals(expected, editor.text.toString())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        settle { File(vault, "Ideas.md").readText() == expected }
        assertEquals(expected, File(vault, "Ideas.md").readText())

        // The laptop adds a heading line while the note is open on the phone.
        File(vault, "Ideas.md").writeText("Intro\n$expected")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        settle { editor.text.startsWith("Intro") }
        assertTrue(editor.text.startsWith("Intro\n# Ideas"))
    }

    private fun boxes(editor: EditText) = editor.text.getSpans(0, editor.length(), TaskBox::class.java)
        .sortedBy(editor.text::getSpanStart)
        .map { editor.text.substring(editor.text.getSpanStart(it), editor.text.getSpanEnd(it)) to it.checked }

    private fun edit(note: String, text: String): EditText {
        File(vault, note).writeText(text)
        return open<EditorActivity>(EditorActivity.intent(context, note, edit = true), "boxes") {
            it.findViewById<EditText>(R.id.editor).length() > 0
        }.findViewById(R.id.editor)
    }

    private var clock = 0L

    /** Taps left of character [at], [by] pixels away. */
    private fun tap(editor: EditText, at: Int, by: Float) {
        val line = editor.layout.getLineForOffset(at)
        val x = editor.totalPaddingLeft + editor.layout.getPrimaryHorizontal(at) - by
        val y = editor.totalPaddingTop + (editor.layout.getLineTop(line) + editor.layout.getLineBottom(line)) / 2f - editor.scrollY
        // Far enough apart not to be a double tap.
        clock += 2_000
        for ((time, action) in listOf(0L to MotionEvent.ACTION_DOWN, 50L to MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(clock, clock + time, action, x, y, 0).let { editor.dispatchTouchEvent(it); it.recycle() }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `tasks are boxes that can be ticked while editing`() {
        val before = "- [ ] one\n  * [x] two\n3. [ ] three\n- plain\n```\n- [ ] code\n```\n- [ ] "
        val editor = edit("Boxes.md", before)
        assertEquals(listOf("- [ ] " to false, "* [x] " to true, "[ ] " to false, "- [ ] " to false), boxes(editor))
        assertEquals(before, editor.text.toString())
        val last = editor.layout.lineCount - 1
        assertTrue(editor.layout.getLineBottom(last) - editor.layout.getLineTop(last) > editor.textSize)

        editor.setSelection(9)
        tap(editor, 6, 10f)
        tap(editor, before.indexOf("two"), 10f)
        val after = before.replace("[ ] one", "[x] one").replace("[x] two", "[ ] two")
        assertEquals(after, editor.text.toString())
        assertEquals(listOf(true, false, false, false), boxes(editor).map { it.second })
        assertEquals(9, editor.selectionStart)
        tap(editor, before.indexOf("plain"), 5f)
        tap(editor, before.indexOf("one") + 2, 1f)
        assertEquals(after, editor.text.toString())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        settle { File(vault, "Boxes.md").readText() == after }
        assertEquals(after, File(vault, "Boxes.md").readText())
    }

    @Test fun `backspace takes a whole box and undo brings it back`() {
        val editor = edit("Boxes.md", "a\n- [ ] one")
        editor.setSelection(8)
        editor.text.delete(7, 8)
        assertEquals("a\none", editor.text.toString())
        assertEquals(2, editor.selectionStart)
        editor.rootView.findViewById<View>(R.id.undo).performClick()
        assertEquals("a\n- [ ] one", editor.text.toString())
        assertEquals(1, boxes(editor).size)
        assertEquals(8, editor.selectionStart)
        editor.rootView.findViewById<View>(R.id.redo).performClick()
        assertEquals("a\none", editor.text.toString())
    }

    private fun bullets(editor: EditText) = editor.text.getSpans(0, editor.length(), Bullet::class.java)
        .map { editor.text.substring(0, editor.text.getSpanStart(it)).count { c -> c == '\n' } }.sorted()

    @Test fun `list items get bullets while editing`() {
        val before = "- one\n  * two\n+ three\n- [ ] task\n1. first\n* * *\n- - -\n---\n*a* b\n-c\n```\n- code\n```\n- "
        val editor = edit("Boxes.md", before)
        assertEquals(listOf(0, 1, 2, 13), bullets(editor))
        assertEquals(listOf("- [ ] " to false), boxes(editor))
        assertEquals(before, editor.text.toString())

        // A tap on the bullet, or left of it, puts the cursor at the start of the item's text.
        tap(editor, 2, 5f)
        assertEquals(2, editor.selectionStart)
        tap(editor, 2, 60f)
        assertEquals(2, editor.selectionStart)
        tap(editor, before.indexOf("two"), 40f)
        assertEquals(before.indexOf("two"), editor.selectionStart)
        assertEquals(before, editor.text.toString())

        editor.setSelection(2)
        editor.text.delete(1, 2)
        assertEquals(before.drop(2), editor.text.toString())
        assertEquals(0, editor.selectionStart)
        editor.rootView.findViewById<View>(R.id.undo).performClick()
        assertEquals(before, editor.text.toString())
        assertEquals(listOf(0, 1, 2, 13), bullets(editor))
    }

    @Test fun `a bullet turns into a box and back`() {
        val editor = edit("Boxes.md", "- one")
        editor.setSelection(5)
        val task = editor.rootView.findViewById<View>(R.id.format_task)
        task.performClick()
        assertEquals("- [ ] one", editor.text.toString())
        assertEquals(emptyList<Int>() to 1, bullets(editor) to boxes(editor).size)
        editor.rootView.findViewById<View>(R.id.undo).performClick()
        assertEquals("- one", editor.text.toString())
        assertEquals(listOf(0) to 0, bullets(editor) to boxes(editor).size)
        editor.append("\n")
        assertEquals("- one\n- ", editor.text.toString())
        assertEquals(listOf(0, 1), bullets(editor))
        for (character in "[ ] ") editor.append(character.toString())
        assertEquals(listOf(0) to 1, bullets(editor) to boxes(editor).size)
        assertEquals(editor.length(), editor.selectionStart)
    }

    @Test fun `items can be made subitems`() {
        val editor = edit("Nested.md", "Title\n- [ ] one\n- [ ] two")
        fun button(id: Int) = editor.rootView.findViewById<View>(id)
        fun cursor(at: Int) {
            editor.setSelection(at)
            shadowOf(Looper.getMainLooper()).idle()
        }
        fun press(id: Int) {
            button(id).performClick()
            shadowOf(Looper.getMainLooper()).idle()
        }
        cursor(0)
        assertEquals(View.VISIBLE, button(R.id.format_heading).visibility)
        assertEquals(View.GONE, button(R.id.format_indent).visibility)
        cursor("Title\n- [ ] one".length)
        assertEquals(View.GONE, button(R.id.format_heading).visibility)
        assertEquals(View.VISIBLE, button(R.id.format_indent).visibility)
        assertEquals(false, button(R.id.format_indent).isEnabled)
        assertEquals(false, button(R.id.format_outdent).isEnabled)

        cursor(editor.length())
        press(R.id.format_indent)
        assertEquals("Title\n- [ ] one\n\t- [ ] two", editor.text.toString())
        assertEquals(editor.length(), editor.selectionStart)
        assertEquals(false, button(R.id.format_indent).isEnabled)
        // A box further right than the first by about its own width.
        fun left(item: String) = editor.layout.getPrimaryHorizontal(editor.text.indexOf(item))
        assertEquals(editor.textSize * 1.5f, left("two") - left("one"), 2f)

        editor.append("\n")
        editor.append("three")
        assertEquals("Title\n- [ ] one\n\t- [ ] two\n\t- [ ] three", editor.text.toString())
        press(R.id.format_outdent)
        assertEquals("Title\n- [ ] one\n\t- [ ] two\n- [ ] three", editor.text.toString())
        press(R.id.undo)
        assertEquals("Title\n- [ ] one\n\t- [ ] two\n\t- [ ] three", editor.text.toString())
    }

    @Test fun `the format bar floats over the text but never over the cursor`() {
        val editor = edit("Boxes.md", (1..60).joinToString("\n") { "- [ ] line number $it goes on for a bit" })
        val activity = editor.context as Activity
        val bar = activity.findViewById<View>(R.id.format_bar)
        fun insets(navigation: Int, keyboard: Int) {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigation))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard)).build()
            ViewCompat.dispatchApplyWindowInsets(activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), insets)
            shadowOf(Looper.getMainLooper()).idle()
        }
        fun bottom(view: View) = IntArray(2).also(view::getLocationInWindow)[1] + view.height
        val screen = activity.window.decorView.height
        for ((navigation, keyboard) in listOf(48 to 0, 48 to 600, 0 to 0)) {
            insets(navigation, keyboard)
            assertEquals("the text reaches the edge or keyboard", screen - keyboard, bottom(editor))
            assertEquals(24 + (if (keyboard > 0) 0 else navigation), screen - keyboard - bottom(bar))
            for (at in listOf(editor.length(), editor.length() / 2, 0, editor.length() / 2)) {
                editor.setSelection(at)
                editor.bringPointIntoView(at)
                val line = editor.layout.getLineForOffset(at)
                val below = editor.totalPaddingTop + editor.layout.getLineBottom(line) - editor.scrollY
                assertTrue("cursor at $at is behind the bar", below <= editor.height - (bottom(editor) - bottom(bar)) - bar.height)
            }
        }
        insets(48, 0)
        editor.scrollTo(0, 500)
        val picture = picture(activity)
        File("build/screens/pill.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Between the bar and the edge of the screen there has to be text, not an empty strip.
        val background = picture.getPixel(2, screen - 2)
        assertTrue((bottom(bar) + 8 until screen).any { y -> (0 until picture.width).any { x -> picture.getPixel(x, y) != background } })
    }

    @Test fun `the cursor skips over a box`() {
        val editor = edit("Boxes.md", "a\n- [ ] one")
        editor.setSelection(4)
        assertEquals(8, editor.selectionStart)
        editor.setSelection(7)
        assertEquals(2, editor.selectionStart)
        // Typing the marker by hand makes a box as soon as it is complete.
        editor.setText("")
        for (character in "- [x]") editor.append(character.toString())
        assertEquals(0, boxes(editor).size)
        editor.append(" ")
        assertEquals(listOf("- [x] " to true), boxes(editor))
        assertEquals(6, editor.selectionStart)
    }

    private companion object {
        const val WIDGET = 5
        val SHOPPING = """
            ---
            tags: [home]
            ---
            ## Groceries
            - [x] Oat milk
            - [ ] Eggs
            - [ ] Coffee beans
              - [ ] decaf too
            - Something sweet
              - or salty

            Bring the **blue** bag, see [[Ideas]] and ==hurry== #home

            > [!tip] Remember
            > The shop closes at *six*

            ```
            total = 12.50
            ```
        """.trimIndent()
    }
}
