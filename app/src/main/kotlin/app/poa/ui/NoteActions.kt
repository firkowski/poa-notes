package app.poa.ui

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.poa.R
import app.poa.core.NoteNames
import app.poa.data.Notes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun AppCompatActivity.renameNote(notes: Notes, path: String, onRenamed: (String) -> Unit) {
    askForText(R.string.rename, NoteNames.title(path), R.string.rename_hint) { title, finish ->
        if (NoteNames.sanitize(title) == null) return@askForText finish(getString(R.string.title_invalid))
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { notes.rename(path, title) } }
                .onSuccess { renamed ->
                    finish(if (renamed == null) getString(R.string.title_taken) else null)
                    if (renamed != null) onRenamed(renamed)
                }.onFailure { finish(getString(R.string.save_failed)) }
        }
    }
}

fun AppCompatActivity.deleteNote(notes: Notes, path: String, onDeleted: () -> Unit) {
    MaterialAlertDialogBuilder(this).setTitle(getString(R.string.delete_title, NoteNames.title(path)))
        .setMessage(R.string.delete_message)
        .setPositiveButton(R.string.delete) { _, _ ->
            lifecycleScope.launch {
                runCatching { withContext(Dispatchers.IO) { notes.trash(path) } }
                    .onSuccess { onDeleted() }
                    .onFailure { Snackbar.make(findViewById(android.R.id.content), R.string.save_failed, Snackbar.LENGTH_LONG).show() }
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
}
