package app.poa.data

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri

class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var folder: Uri?
        get() = store.getString("folder", null)?.toUri()
        set(value) = store.edit { putString("folder", value?.toString()) }

    var sortByName: Boolean
        get() = store.getBoolean("sort_by_name", false)
        set(value) = store.edit { putBoolean("sort_by_name", value) }

    var readingView: Boolean
        get() = store.getBoolean("reading_view", false)
        set(value) = store.edit { putBoolean("reading_view", value) }

    var textSize: Int
        get() = store.getInt("text_size", 17)
        set(value) = store.edit { putInt("text_size", value) }

    var monospace: Boolean
        get() = store.getBoolean("monospace", false)
        set(value) = store.edit { putBoolean("monospace", value) }

    /** Pure black instead of dark gray when the system is in dark mode. */
    var pitchBlack: Boolean
        get() = store.getBoolean("pitch_black", false)
        set(value) = store.edit { putBoolean("pitch_black", value) }
}
