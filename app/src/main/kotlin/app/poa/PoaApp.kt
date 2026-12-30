package app.poa

import android.app.Application
import app.poa.data.Notes
import app.poa.widget.NoteWidget
import app.poa.widget.WidgetRefreshJob
import com.google.android.material.color.DynamicColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** For work that must finish even if the screen that started it is gone, such as saving. */
val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

class PoaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        Notes.get(this).onChanged = { paths ->
            appScope.launch { NoteWidget.refresh(this@PoaApp) { it.path in paths } }
        }
        if (NoteWidget.ids(this).isNotEmpty()) WidgetRefreshJob.schedule(this)
    }
}
