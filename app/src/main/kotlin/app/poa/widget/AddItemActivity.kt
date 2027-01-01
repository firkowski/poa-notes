package app.poa.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import app.poa.R
import app.poa.appScope
import app.poa.core.NoteNames
import app.poa.data.Notes
import app.poa.databinding.DialogTextBinding
import app.poa.ui.ThemedActivity
import app.poa.ui.onSubmit
import app.poa.ui.showWithKeyboard
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Asks for a new task over the home screen, as widgets can't have text fields themselves. Closes once
 * it is saved.
 */
class AddItemActivity : ThemedActivity() {
    private lateinit var binding: DialogTextBinding
    private lateinit var path: String
    private var dialog: AlertDialog? = null
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        path = intent.getStringExtra(EXTRA_PATH) ?: return finish()
        binding = DialogTextBinding.inflate(layoutInflater)
        binding.inputLayout.hint = getString(R.string.add_item)
        binding.input.setText(savedInstanceState?.getString(STATE))
        binding.input.setSelection(binding.input.length())
        binding.input.onSubmit(::add)
        dialog = MaterialAlertDialogBuilder(this).setTitle(NoteNames.title(path)).setView(binding.root)
            .setPositiveButton(R.string.add, null).setNegativeButton(android.R.string.cancel, null)
            // Turning the phone also closes the dialog, but only to show it again.
            .setOnDismissListener { if (!isChangingConfigurations) finish() }
            .create().also {
                it.showWithKeyboard(binding.input, resize = true)
                // Set afterwards, or the button would close the dialog before the item is saved.
                it.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { add() }
            }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::binding.isInitialized) outState.putString(STATE, binding.input.text.toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        dialog?.dismiss()
    }

    private fun add() {
        val title = binding.input.text.toString()
        if (title.isBlank() || saving) return
        saving = true
        val context = applicationContext
        appScope.launch {
            val problem = try {
                if (Notes.get(context).addTask(path, title)) null else R.string.widget_note_missing
            } catch (e: IOException) {
                Log.w("AddItem", "Could not add a task", e)
                R.string.save_failed
            }
            context.mainExecutor.execute { done(problem) }
        }
    }

    private fun done(problem: Int?) {
        saving = false
        when {
            problem == null -> dialog?.dismiss()
            isDestroyed -> Toast.makeText(applicationContext, problem, Toast.LENGTH_LONG).show()
            else -> binding.inputLayout.error = getString(problem)
        }
    }

    companion object {
        private const val EXTRA_PATH = "path"
        private const val STATE = "text"

        /** Starts afresh each time: one left open earlier may be for a note the widget no longer shows. */
        fun intent(context: Context, id: Int, path: String): Intent = Intent(context, AddItemActivity::class.java)
            .setData(Uri.parse("poa:widget/$id/add"))
            .putExtra(EXTRA_PATH, path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
