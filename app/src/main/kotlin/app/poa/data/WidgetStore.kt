package app.poa.data

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import org.json.JSONObject

data class WidgetSettings(
    val path: String = "",
    /** Opaque; see [opacity]. */
    val background: Int = Color.rgb(0x1E, 0x1F, 0x24),
    /** 0 (fully see-through) to 100. */
    val opacity: Int = 80,
    val textColor: Int = Color.WHITE,
    val textSize: Int = 15,
    val align: Align = Align.START,
    val monospace: Boolean = false,
    val showTitle: Boolean = true,
    val hideDone: Boolean = false,
    val showAdd: Boolean = true,
) {
    enum class Align(val gravity: Int) { START(Gravity.START), CENTER(Gravity.CENTER_HORIZONTAL), END(Gravity.END) }

    fun fadedText(alpha: Float) = ColorUtils.setAlphaComponent(textColor, (Color.alpha(textColor) * alpha).toInt())

    fun toJson(): String = JSONObject()
        .put("path", path).put("background", background).put("opacity", opacity).put("textColor", textColor)
        .put("textSize", textSize).put("align", align.name).put("monospace", monospace)
        .put("showTitle", showTitle).put("hideDone", hideDone).put("showAdd", showAdd).toString()

    companion object {
        fun fromJson(json: String): WidgetSettings {
            val o = JSONObject(json)
            val d = WidgetSettings()
            return WidgetSettings(
                path = o.optString("path"),
                background = o.optInt("background", d.background),
                opacity = o.optInt("opacity", d.opacity).coerceIn(0, 100),
                textColor = o.optInt("textColor", d.textColor),
                textSize = o.optInt("textSize", d.textSize),
                align = Align.entries.firstOrNull { it.name == o.optString("align") } ?: d.align,
                monospace = o.optBoolean("monospace"),
                showTitle = o.optBoolean("showTitle", d.showTitle),
                hideDone = o.optBoolean("hideDone"),
                showAdd = o.optBoolean("showAdd", d.showAdd),
            )
        }
    }
}

/** Which note each home screen widget shows, and how it looks. */
class WidgetStore(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    operator fun get(id: Int): WidgetSettings? = store.getString("widget_$id", null)?.let(WidgetSettings::fromJson)

    /** Also remembered as the starting look of the next widget. */
    operator fun set(id: Int, settings: WidgetSettings) = store.edit {
        putString("widget_$id", settings.toJson())
        putString("last_look", settings.copy(path = "").toJson())
    }

    val lastLook: WidgetSettings get() = store.getString("last_look", null)?.let(WidgetSettings::fromJson) ?: WidgetSettings()

    /** File version last drawn, so that background checks only redraw what changed. */
    fun shown(id: Int): String? = store.getString("shown_$id", null)

    fun setShown(id: Int, version: String) = store.edit { putString("shown_$id", version) }

    fun remove(id: Int) = store.edit {
        remove("widget_$id")
        remove("shown_$id")
    }

    fun moveNote(from: String, to: String) {
        for (key in store.all.keys.filter { it.startsWith("widget_") }) {
            val settings = WidgetSettings.fromJson(store.getString(key, null) ?: continue)
            if (settings.path == from) store.edit { putString(key, settings.copy(path = to).toJson()) }
        }
    }
}
