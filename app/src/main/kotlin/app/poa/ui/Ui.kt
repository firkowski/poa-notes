package app.poa.ui

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import app.poa.R
import app.poa.core.NoteNames
import app.poa.data.NoteFile
import app.poa.databinding.DialogPickNoteBinding
import app.poa.databinding.DialogTextBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.text.format.DateUtils
import android.widget.ArrayAdapter
import androidx.core.widget.doAfterTextChanged

/** Keeps content clear of the system bars, the camera cutout and the keyboard. */
fun View.padForSystemBars() = ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
    val bars = insets.getInsets(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
    )
    view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
    WindowInsetsCompat.CONSUMED
}

fun Context.relativeTime(millis: Long): CharSequence =
    if (System.currentTimeMillis() - millis in 0 until DateUtils.MINUTE_IN_MILLIS) getString(R.string.just_now)
    else DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)

/** One-line text prompt. [onDone] returns an error to show, or null to close the dialog. */
fun Activity.askForText(title: Int, initial: String, message: Int? = null, onDone: (String, (String?) -> Unit) -> Unit): AlertDialog {
    val binding = DialogTextBinding.inflate(layoutInflater)
    binding.input.setText(initial)
    binding.input.selectAll()
    val dialog = MaterialAlertDialogBuilder(this).setTitle(title).setView(binding.root)
        .apply { if (message != null) setMessage(message) }
        .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).create()
    fun submit() = onDone(binding.input.text.toString()) { error ->
        if (error == null) dialog.dismiss() else binding.inputLayout.error = error
    }
    dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() } }
    binding.input.onSubmit(::submit)
    dialog.showWithKeyboard(binding.input)
    return dialog
}

fun EditText.onSubmit(action: () -> Unit) = setOnEditorActionListener { _, id, _ ->
    (id == EditorInfo.IME_ACTION_DONE).also { if (it) action() }
}

/**
 * With [resize], the whole dialog is kept clear of the keyboard; otherwise only [field] is sure to be.
 * Changing the window's attributes after this would keep the keyboard from opening.
 */
@Suppress("DEPRECATION") // The replacements don't work before the dialog has focus, or are for windows that fill the screen.
fun AlertDialog.showWithKeyboard(field: EditText, resize: Boolean = false) {
    val adjust = if (resize) LayoutParams.SOFT_INPUT_ADJUST_RESIZE else LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED
    window?.setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_VISIBLE or adjust)
    show()
    field.requestFocus()
}

/** Searchable list of every note. */
fun Activity.pickNote(notes: List<NoteFile>, onPicked: (String) -> Unit) {
    val binding = DialogPickNoteBinding.inflate(layoutInflater)
    val sorted = notes.sortedByDescending { it.stat.modified }.map { it.path }
    var shown = sorted
    val adapter = ArrayAdapter<String>(this, R.layout.item_pick_note)
    fun label(path: String) = path.removeSuffix(NoteNames.EXTENSION)
    adapter.addAll(shown.map(::label))
    binding.notes.adapter = adapter
    binding.notes.emptyView = binding.empty
    val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.choose_note).setView(binding.root)
        .setNegativeButton(android.R.string.cancel, null).show()
    binding.filter.doAfterTextChanged { text ->
        val words = text.toString().lowercase().split(' ').filter { it.isNotEmpty() }
        shown = sorted.filter { path -> words.all { it in path.lowercase() } }
        adapter.clear()
        adapter.addAll(shown.map(::label))
    }
    binding.notes.setOnItemClickListener { _, _, position, _ ->
        dialog.dismiss()
        onPicked(shown[position])
    }
}
