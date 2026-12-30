package app.poa.widget

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import app.poa.R
import app.poa.appScope
import app.poa.data.Notes
import app.poa.ui.EditorActivity
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Invisible stop between a tap on a widget row and what it does. A list in a widget can have only
 * one kind of target, and it has to be an activity for opening a note to be allowed.
 */
class WidgetClickActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PATH)
        val source = intent.getStringExtra(EXTRA_TASK_SOURCE)
        when {
            path.isNullOrEmpty() -> Unit
            source == null -> startActivities(EditorActivity.fromWidget(this, path))
            else -> tick(path, intent.getIntExtra(EXTRA_TASK_LINE, 0), source)
        }
        finish()
    }

    private fun tick(path: String, line: Int, source: String) {
        val context = applicationContext
        appScope.launch {
            val problem = try {
                if (Notes.get(context).toggleTask(path, line, source)) return@launch
                R.string.task_changed
            } catch (e: IOException) {
                Log.w("WidgetClick", "Could not tick a task", e)
                R.string.save_failed
            }
            NoteWidget.refresh(context) { it.path == path }
            context.mainExecutor.execute { Toast.makeText(context, problem, Toast.LENGTH_LONG).show() }
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_TASK_LINE = "line"
        const val EXTRA_TASK_SOURCE = "source"
    }
}
