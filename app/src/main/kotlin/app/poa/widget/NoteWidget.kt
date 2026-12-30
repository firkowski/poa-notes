package app.poa.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.util.Log
import app.poa.R
import app.poa.appScope
import app.poa.data.Loaded
import app.poa.data.Notes
import app.poa.data.Stat
import app.poa.data.WidgetSettings
import app.poa.data.WidgetStore
import kotlinx.coroutines.launch
import java.io.IOException

class NoteWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetRefreshJob.schedule(context)
        val pending = goAsync()
        appScope.launch {
            try {
                ids.forEach { draw(context, it) }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = WidgetStore(context)
        ids.forEach(store::remove)
    }

    override fun onDisabled(context: Context) = WidgetRefreshJob.cancel(context)

    companion object {
        private const val TAG = "NoteWidget"

        fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NoteWidget::class.java))

        /** Redraws the widgets matching [filter]. Blocks; call it off the main thread. */
        fun refresh(context: Context, filter: (WidgetSettings) -> Boolean = { true }) {
            val store = WidgetStore(context)
            for (id in ids(context)) if (store[id]?.let(filter) == true) draw(context, id)
        }

        /** Redraws only widgets whose file isn't the version they show. */
        fun refreshStale(context: Context) {
            val store = WidgetStore(context)
            for (id in ids(context)) {
                val settings = store[id] ?: continue
                val version = try {
                    version(settings, Notes.get(context).vault().stat(settings.path))
                } catch (_: IOException) {
                    UNAVAILABLE
                }
                if (version != store.shown(id)) draw(context, id)
            }
        }

        @Synchronized
        fun draw(context: Context, id: Int) {
            val store = WidgetStore(context)
            val settings = store[id]
            var version = UNAVAILABLE
            val content = when {
                settings == null -> WidgetContent.Message(context.getString(R.string.widget_tap_to_set_up), true)
                else -> try {
                    val loaded = Notes.get(context).load(settings.path)
                    version = version(settings, (loaded as? Loaded.Note)?.stat)
                    content(context, loaded)
                } catch (e: IOException) {
                    Log.w(TAG, "Could not load the note for widget $id", e)
                    WidgetContent.Message(context.getString(R.string.widget_no_access), false)
                }
            }
            AppWidgetManager.getInstance(context)
                .updateAppWidget(id, WidgetRenderer(context).render(id, settings ?: WidgetSettings(), content))
            if (settings != null) store.setShown(id, version)
        }

        fun content(context: Context, loaded: Loaded): WidgetContent = when (loaded) {
            is Loaded.Note -> WidgetContent.Note(loaded.text)
            Loaded.Missing -> WidgetContent.Message(context.getString(R.string.widget_note_missing), true)
            Loaded.NotText -> WidgetContent.Message(context.getString(R.string.not_text), false)
            Loaded.TooLarge -> WidgetContent.Message(context.getString(R.string.too_large), false)
        }

        private const val UNAVAILABLE = "unavailable"

        private fun version(settings: WidgetSettings, stat: Stat?) =
            if (stat == null) "${settings.path}:missing" else "${settings.path}:${stat.modified}:${stat.size}"
    }
}
