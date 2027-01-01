package app.poa.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.view.MenuItem
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.activity.viewModels
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.marginBottom
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.poa.R
import app.poa.appScope
import app.poa.core.Block
import app.poa.core.Editing
import app.poa.core.Markdown
import app.poa.core.Merge
import app.poa.core.NoteNames
import app.poa.core.TextEdit
import app.poa.data.Loaded
import app.poa.data.Notes
import app.poa.data.Prefs
import app.poa.data.Saved
import app.poa.data.Stat
import app.poa.databinding.ActivityEditorBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Survives rotation, so that unsaved text and undo history do too. */
class EditorState : ViewModel() {
    var path = ""
    var reading = false

    /** The text the file and the editor last agreed on. Null until the note is loaded. */
    var base: String? = null
    var text = ""
    var stat: Stat? = null
    val history = History()

    /** The note vanished and the user hasn't said yet what to do about it. */
    var gone = false
    val syncing = Mutex()
}

class EditorActivity : ThemedActivity() {
    private lateinit var binding: ActivityEditorBinding
    private val state: EditorState by viewModels()
    private val notes by lazy { Notes.get(this) }
    private val prefs by lazy { Prefs(this) }
    private lateinit var highlighter: MarkdownHighlighter
    private lateinit var blocks: BlockAdapter
    private var saveSoon: Job? = null
    private var restyleSoon: Job? = null
    private var recording = true
    private val cursorMoved = Runnable { showListButtons() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        makeRoom()
        if (state.path.isEmpty()) {
            state.path = savedInstanceState?.getString(EXTRA_PATH) ?: intent.getStringExtra(EXTRA_PATH).orEmpty()
            // A new note may have the name of one that was removed on another device.
            if (intent.getBooleanExtra(EXTRA_EDIT, false)) prefs.setReading(state.path, false)
            state.reading = prefs.isReading(state.path)
        }
        if (state.path.isEmpty()) return finish()
        setUpViews()
        if (state.base == null) load() else ready()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_PATH, state.path)
    }

    override fun onPause() {
        super.onPause()
        if (state.base != null) sync()
    }

    /**
     * Notes reach down to the edge of the screen, behind the navigation bar and the floating format bar. The
     * padding lets their end be scrolled clear of both, and keeps the cursor from hiding there.
     */
    private fun makeRoom() = with(binding) {
        val barMargin = formatBar.marginBottom
        val editorPadding = editor.paddingBottom
        val readerPadding = reader.paddingBottom
        fun place(below: Int) {
            formatBar.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = barMargin + below }
            editor.updatePadding(bottom = editorPadding + formatBar.layoutParams.height + barMargin + below)
            reader.updatePadding(bottom = readerPadding + below)
        }
        place(0)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bars.left, bars.top, bars.right, keyboard)
            place(if (keyboard > 0) 0 else bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setUpViews() = with(binding) {
        val textColor = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface)
        val accent = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary)
        highlighter = MarkdownHighlighter(
            accent, ColorUtils.setAlphaComponent(textColor, 0x99), ColorUtils.setAlphaComponent(textColor, 0x14),
            makeBox = { checked -> TaskBox(this@EditorActivity, checked, if (checked) accent else textColor) },
            makeBullet = { Bullet(textColor) },
        )
        blocks = BlockAdapter(
            RichTextStyler(textColor, prefs.monospace, accent, ::openLink), prefs.textSize.toFloat(), ::toggle,
        )
        reader.adapter = blocks
        reader.itemAnimator = null
        editor.textSize = prefs.textSize.toFloat()
        if (prefs.monospace) editor.typeface = Typeface.MONOSPACE
        editor.addTextChangedListener(Watcher())
        editor.onToggle = ::toggle
        // Later, because the text may be in the middle of a change.
        editor.onSelect = {
            editor.removeCallbacks(cursorMoved)
            editor.post(cursorMoved)
        }

        toolbar.setNavigationOnClickListener { finish() }
        toolbar.setOnMenuItemClickListener(::onMenu)
        toolbar.setOnClickListener { if (state.base != null) rename() }

        formatTask.setOnClickListener { format(Editing::toggleTasks) }
        formatList.setOnClickListener { format(Editing::toggleBullets) }
        formatOutdent.setOnClickListener { format(Editing::outdent) }
        formatIndent.setOnClickListener { format(Editing::indent) }
        formatHeading.setOnClickListener { format(Editing::cycleHeading) }
        formatBold.setOnClickListener { format { text, from, to -> Editing.toggleWrap(text, from, to, "**") } }
        formatItalic.setOnClickListener { format { text, from, to -> Editing.toggleWrap(text, from, to, "*") } }
        formatLink.setOnClickListener { insertLink() }
        undo.setOnClickListener { state.history.undo()?.let(::replay) }
        redo.setOnClickListener { state.history.redo()?.let(::replay) }
        showTitle()
    }

    private fun showTitle() {
        binding.toolbar.title = NoteNames.title(state.path)
        binding.toolbar.subtitle = NoteNames.folder(state.path).ifEmpty { null }
    }

    private fun load() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { notes.load(state.path) } }.getOrNull()
            when (loaded) {
                is Loaded.Note -> {
                    state.base = loaded.text
                    state.text = loaded.text
                    state.stat = loaded.stat
                    ready()
                    if (intent.getBooleanExtra(EXTRA_EDIT, false)) startTyping()
                }
                Loaded.Missing -> cannotOpen(R.string.widget_note_missing)
                Loaded.NotText -> cannotOpen(R.string.not_text)
                Loaded.TooLarge -> cannotOpen(R.string.too_large)
                null -> cannotOpen(R.string.folder_unavailable)
            }
        }
    }

    private fun cannotOpen(reason: Int) {
        MaterialAlertDialogBuilder(this).setTitle(NoteNames.title(state.path)).setMessage(reason)
            .setPositiveButton(android.R.string.ok, null).setOnDismissListener { finish() }.show()
    }

    /** The note is in memory: show it and start watching the file for changes from other devices. */
    private fun ready() {
        recording = false
        binding.editor.setText(state.text)
        recording = true
        highlighter.highlight(binding.editor.content)
        showMode()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val stat = withContext(Dispatchers.IO) { runCatching { notes.vault().stat(state.path) } }
                    if (stat.isSuccess && stat.getOrNull() != state.stat && !state.gone) sync()
                    delay(POLL_MS)
                }
            }
        }
    }

    private fun startTyping() {
        binding.editor.requestFocus()
        binding.editor.setSelection(binding.editor.length())
        binding.editor.postDelayed({ getSystemService<InputMethodManager>()?.showSoftInput(binding.editor, 0) }, 200)
    }

    private fun showMode() = with(binding) {
        val loaded = state.base != null
        editor.isVisible = loaded && !state.reading
        reader.isVisible = loaded && state.reading
        formatBar.isVisible = loaded && !state.reading
        toolbar.menu.findItem(R.id.mode).run {
            setIcon(if (state.reading) R.drawable.ic_edit else R.drawable.ic_view)
            setTitle(if (state.reading) R.string.edit else R.string.read)
            isVisible = loaded
        }
        toolbar.menu.setGroupVisible(R.id.needs_note, loaded)
        if (state.reading) {
            getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(root.windowToken, 0)
            showBlocks()
        }
        showHistory()
    }

    private fun showBlocks() {
        val parsed = Markdown.parse(state.text)
        blocks.submitList(parsed)
        binding.readerEmpty.isVisible = state.reading && parsed.isEmpty()
    }

    private fun showHistory() {
        binding.undo.isEnabled = state.history.canUndo
        binding.redo.isEnabled = state.history.canRedo
    }

    /** List items can't be headings, so the buttons to move them take the place of that one. */
    private fun showListButtons() = with(binding) {
        val text = editor.content.toString()
        val (from, to) = selection()
        val inList = Editing.isInList(text, from, to)
        formatHeading.isVisible = !inList
        formatOutdent.isVisible = inList
        formatIndent.isVisible = inList
        formatOutdent.isEnabled = inList && Editing.outdent(text, from, to) != null
        formatIndent.isEnabled = inList && Editing.indent(text, from, to) != null
    }

    // --- Editing

    private inner class Watcher : TextWatcher {
        private var before = ""
        private var start = 0
        private var added = 0

        /** Where the marker begins whose last character is being deleted, or -1. */
        private var marker = -1

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            before = s.substring(start, start + count)
            marker = if (recording && count == 1 && after == 0) Marker.endingAt(s as Spanned, start + 1) else -1
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            this.start = start
            added = count
        }

        override fun afterTextChanged(text: Editable) {
            if (!recording) return
            if (marker >= 0) return removeMarker(text, marker, start, before)
            val from = start
            val after = text.substring(from, from + added)
            state.history.record(History.Change(from, before, after))
            // A break typed on its own, as opposed to pasted text that happens to contain one.
            val typedBreak = after == "\n" && before.isEmpty()
            changed(text, from, from + added)
            if (typedBreak) Editing.continueList(text.toString(), from + 1)?.let(::apply)
        }
    }

    /** Backspace right after a box or bullet takes all of it away instead of baring what is left of it. */
    private fun removeMarker(text: Editable, from: Int, to: Int, deleted: String) {
        state.history.record(History.Change(from, text.substring(from, to) + deleted, ""))
        recording = false
        text.delete(from, to)
        recording = true
        changed(text, from, from)
    }

    private fun changed(text: Editable, from: Int, to: Int) {
        state.text = text.toString()
        highlighter.highlight(text, from, to)
        showHistory()
        saveSoon?.cancel()
        saveSoon = lifecycleScope.launch {
            delay(SAVE_DELAY_MS)
            sync()
        }
        // Opening or closing a code block restyles lines that weren't touched.
        restyleSoon?.cancel()
        restyleSoon = lifecycleScope.launch {
            delay(SAVE_DELAY_MS)
            highlighter.highlight(text)
        }
    }

    /** Goes through the text field, so that it is recorded for undo and saved like typing. */
    private fun apply(edit: TextEdit) {
        binding.editor.content.replace(edit.start, edit.end, edit.replacement)
        val length = binding.editor.length()
        binding.editor.setSelection(edit.selectionStart.coerceIn(0, length), edit.selectionEnd.coerceIn(0, length))
    }

    private fun selection(): Pair<Int, Int> {
        val (a, b) = binding.editor.selectionStart.coerceAtLeast(0) to binding.editor.selectionEnd.coerceAtLeast(0)
        return minOf(a, b) to maxOf(a, b)
    }

    private fun format(change: (String, Int, Int) -> TextEdit?) {
        val (from, to) = selection()
        change(state.text, from, to)?.let(::apply)
    }

    private fun replay(change: History.Change) {
        val text = binding.editor.content
        recording = false
        text.replace(change.start, change.start + change.before.length, change.after)
        recording = true
        binding.editor.setSelection(change.start + change.after.length)
        changed(text, change.start, change.start + change.after.length)
    }

    private fun toggle(block: Block) {
        val changed = Editing.toggleTaskLine(state.text, block.line, block.source) ?: return showBlocks()
        Editing.diff(state.text, changed, 0)?.let(::apply)
        showBlocks()
        sync()
    }

    /** A tap on a box in the text being edited; the cursor stays where it is. */
    private fun toggle(box: TaskBox) {
        val text = binding.editor.content
        val mark = text.lastIndexOf(']', text.getSpanEnd(box) - 1) - 1
        text.replace(mark, mark + 1, if (box.checked) " " else "x")
    }

    private fun insertLink() {
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) { runCatching { notes.list().notes }.getOrNull() } ?: return@launch
            pickNote(all) { path ->
                val title = NoteNames.title(path)
                // Obsidian writes the bare name unless two notes share it.
                val shared = all.count { NoteNames.title(it.path).equals(title, ignoreCase = true) } > 1
                val target = if (shared) path.removeSuffix(NoteNames.EXTENSION) + "|" + title else title
                val at = binding.editor.selectionEnd.coerceAtLeast(0)
                apply(TextEdit(at, at, "[[$target]]", at + target.length + 4))
            }
        }
    }

    private fun openLink(target: String, isNote: Boolean) {
        if (!isNote && target.contains("://")) {
            val opened = runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
            if (opened.isFailure) message(R.string.no_app)
            return
        }
        lifecycleScope.launch {
            val name = if (isNote) target else Uri.decode(target)
            val all = withContext(Dispatchers.IO) { runCatching { notes.list().notes }.getOrNull() }.orEmpty().map { it.path }
            val found = NoteNames.resolveLink(name, state.path, all)
            if (found != null) startActivity(intent(this@EditorActivity, found)) else message(R.string.link_not_found)
        }
    }

    // --- Keeping the file and the editor in step

    /**
     * Saves local changes and picks up remote ones. Runs outside the screen's lifetime so that
     * leaving right after typing can't lose anything.
     */
    private fun sync() {
        val state = state
        val notes = notes
        saveSoon?.cancel()
        appScope.launch(Dispatchers.Main.immediate) {
            state.syncing.withLock {
                if (state.gone) return@withLock
                val base = state.base ?: return@withLock
                val sent = state.text
                val result = appScope.async { runCatching { notes.sync(state.path, base, sent) } }.await()
                result.onSuccess { settle(sent, it) }.onFailure {
                    if (!isDestroyed) snackbar(getString(R.string.save_failed), Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.retry) { sync() }.show()
                }
            }
        }
    }

    private fun settle(sent: String, saved: Saved) {
        if (saved.gone) {
            state.gone = true
            if (!isDestroyed) askAboutGone()
            return
        }
        state.stat = saved.stat
        // Typing may have continued while saving; fold what the file gained into that.
        val merged = Merge.merge(sent, state.text, saved.text)
        if (merged == null) {
            // Leave the base alone: the next save sees both versions and keeps a copy of each.
            state.stat = null
            return
        }
        state.base = saved.text
        if (merged != state.text) {
            state.text = merged
            if (!isDestroyed) showRemoteChange(merged)
        }
        if (saved.conflictCopy != null && !isDestroyed) {
            snackbar(getString(R.string.conflict_saved, NoteNames.title(saved.conflictCopy)), Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.open) { startActivity(intent(this, saved.conflictCopy)) }.show()
        }
    }

    private fun showRemoteChange(text: String) {
        val edit = Editing.diff(binding.editor.content.toString(), text, binding.editor.selectionEnd.coerceAtLeast(0))
        if (edit != null) {
            val editable = binding.editor.content
            state.history.record(History.Change(edit.start, editable.substring(edit.start, edit.end), edit.replacement))
            recording = false
            editable.replace(edit.start, edit.end, edit.replacement)
            recording = true
            binding.editor.setSelection(edit.selectionStart.coerceIn(0, editable.length))
            highlighter.highlight(editable, edit.start, edit.start + edit.replacement.length)
            showHistory()
        }
        if (state.reading) showBlocks()
    }

    private fun askAboutGone() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.gone_title).setMessage(R.string.gone_message)
            .setCancelable(false)
            .setPositiveButton(R.string.close) { _, _ -> finish() }
            .setNegativeButton(R.string.keep_here) { _, _ ->
                // An empty base makes everything count as unsaved, so the file is written again.
                state.gone = false
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            notes.create(NoteNames.folder(state.path), NoteNames.title(state.path), state.text)
                        }
                    }.onSuccess {
                        state.path = it
                        state.base = state.text
                        showTitle()
                    }.onFailure { message(R.string.save_failed) }
                }
            }.show()
    }

    // --- Menu

    private fun onMenu(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.mode -> {
                state.reading = !state.reading
                prefs.setReading(state.path, state.reading)
                binding.readerEmpty.isVisible = false
                showMode()
            }
            R.id.share -> startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, state.text)
                        .putExtra(Intent.EXTRA_SUBJECT, NoteNames.title(state.path)),
                    null,
                ),
            )
            R.id.rename -> rename()
            R.id.delete -> deleteNote(notes, state.path) {
                state.gone = true
                finish()
            }
        }
        return true
    }

    private fun rename() = renameNote(notes, state.path) {
        state.path = it
        showTitle()
    }

    private fun message(text: Int) = snackbar(getString(text), Snackbar.LENGTH_LONG).show()

    private fun snackbar(text: String, duration: Int): Snackbar =
        Snackbar.make(binding.root, text, duration).setAnchorView(binding.formatBar.takeIf { it.isVisible })

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_EDIT = "edit"
        private const val SAVE_DELAY_MS = 800L
        private const val POLL_MS = 2_000L

        fun intent(context: Context, path: String, edit: Boolean = false): Intent =
            Intent(context, EditorActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(EXTRA_EDIT, edit)

        /**
         * The note with the list of notes behind it, so that going back works as if it was opened from there.
         * The list has the intent of the app icon; with another, the icon would open a second list on top.
         */
        fun fromWidget(context: Context, path: String): Array<Intent> = arrayOf(
            Intent.makeMainActivity(ComponentName(context, MainActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            intent(context, path),
        )
    }
}
