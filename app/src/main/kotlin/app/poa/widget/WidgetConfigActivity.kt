package app.poa.widget

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.lifecycle.lifecycleScope
import app.poa.R
import app.poa.appScope
import app.poa.core.NoteNames
import app.poa.data.NoteFile
import app.poa.data.Notes
import app.poa.data.WidgetSettings
import app.poa.data.WidgetStore
import app.poa.databinding.ActivityWidgetConfigBinding
import app.poa.ui.MainActivity
import app.poa.ui.ThemedActivity
import app.poa.ui.colorDot
import app.poa.ui.padForSystemBars
import app.poa.ui.pickColor
import app.poa.ui.pickNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Opened by the launcher when a widget is added, and again by its "edit" button (long-press the
 * widget). The preview is the real widget drawn over the real wallpaper, so what you see here is
 * what you get.
 */
class WidgetConfigActivity : ThemedActivity() {
    private lateinit var binding: ActivityWidgetConfigBinding
    private lateinit var widgetView: AppWidgetHostView
    private lateinit var settings: WidgetSettings
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var content: WidgetContent? = null
    private var notes: List<NoteFile>? = null
    private var loading: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Backing out must not leave a half-made widget behind.
        setResult(Activity.RESULT_CANCELED, result())
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)
        if (info == null || info.provider.packageName != packageName) return finish()

        val store = WidgetStore(this)
        val existing = store[widgetId]
        settings = savedInstanceState?.getString(STATE)?.let(WidgetSettings::fromJson) ?: existing ?: store.lastLook

        binding = ActivityWidgetConfigBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        // Not this activity as context: AppCompat would swap in its own ImageView, which widgets can't use.
        widgetView = object : AppWidgetHostView(applicationContext) {
            // Look, don't touch: a tap here would tick a real task.
            override fun onInterceptTouchEvent(event: MotionEvent) = true
        }
        widgetView.setAppWidget(widgetId, info)
        binding.preview.addView(widgetView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bindControls()
        if (Notes.get(this).isConfigured) loadNotes() else {
            binding.note.setText(R.string.choose_folder_first)
            binding.note.setOnClickListener { startActivity(Intent(this, MainActivity::class.java)) }
        }
        loadContent()
    }

    override fun onStart() {
        super.onStart()
        if (::binding.isInitialized && notes == null && Notes.get(this).isConfigured) loadNotes()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::settings.isInitialized) outState.putString(STATE, settings.toJson())
    }

    private fun bindControls() = with(binding) {
        opacity.value = settings.opacity.toFloat()
        opacity.addOnChangeListener { _, value, _ -> change { copy(opacity = value.toInt()) } }
        opacity.setLabelFormatter { getString(R.string.percent, it.toInt()) }
        textSize.value = settings.textSize.toFloat().coerceIn(textSize.valueFrom, textSize.valueTo)
        textSize.addOnChangeListener { _, value, _ -> change { copy(textSize = value.toInt()) } }

        background.setOnClickListener {
            pickColor(R.string.background_color, settings.background) { change { copy(background = it) } }
        }
        textColor.setOnClickListener {
            pickColor(R.string.text_color, settings.textColor) { change { copy(textColor = it) } }
        }
        align.check(
            when (settings.align) {
                WidgetSettings.Align.START -> R.id.align_start
                WidgetSettings.Align.CENTER -> R.id.align_center
                WidgetSettings.Align.END -> R.id.align_end
            },
        )
        align.addOnButtonCheckedListener { _, id, checked ->
            if (checked) change {
                copy(
                    align = when (id) {
                        R.id.align_center -> WidgetSettings.Align.CENTER
                        R.id.align_end -> WidgetSettings.Align.END
                        else -> WidgetSettings.Align.START
                    },
                )
            }
        }
        showTitle.isChecked = settings.showTitle
        showTitle.setOnCheckedChangeListener { _, on -> change { copy(showTitle = on) } }
        hideDone.isChecked = settings.hideDone
        hideDone.setOnCheckedChangeListener { _, on -> change { copy(hideDone = on) } }
        showAdd.isChecked = settings.showAdd
        showAdd.setOnCheckedChangeListener { _, on -> change { copy(showAdd = on) } }
        monospace.isChecked = settings.monospace
        monospace.setOnCheckedChangeListener { _, on -> change { copy(monospace = on) } }
        save.setOnClickListener { save() }
        cancel.setOnClickListener { finish() }
        show()
    }

    private fun change(update: WidgetSettings.() -> WidgetSettings) {
        settings = settings.update()
        show()
    }

    private fun show() = with(binding) {
        backgroundDot.background = colorDot(backgroundDot, settings.background)
        textColorDot.background = colorDot(textColorDot, settings.textColor)
        opacityValue.text = getString(R.string.percent, settings.opacity)
        textSizeValue.text = settings.textSize.toString()
        if (Notes.get(this@WidgetConfigActivity).isConfigured) {
            note.text = if (settings.path.isEmpty()) getString(R.string.choose_note) else NoteNames.title(settings.path)
        }
        save.isEnabled = settings.path.isNotEmpty()
        val shown = content ?: WidgetContent.Note(getString(R.string.sample_note))
        val titled = if (settings.path.isEmpty()) settings.copy(path = getString(R.string.sample_title)) else settings
        widgetView.updateAppWidget(WidgetRenderer(this@WidgetConfigActivity, interactive = false).render(widgetId, titled, shown))
    }

    private fun loadNotes() {
        lifecycleScope.launch {
            val found = try {
                withContext(Dispatchers.IO) { Notes.get(this@WidgetConfigActivity).list().notes }
            } catch (_: IOException) {
                binding.note.setText(R.string.widget_no_access)
                return@launch
            }
            notes = found
            show()
            binding.note.setOnClickListener {
                pickNote(found) { path ->
                    change { copy(path = path) }
                    loadContent()
                }
            }
        }
    }

    private fun loadContent() {
        val path = settings.path.ifEmpty { return }
        loading?.cancel()
        loading = lifecycleScope.launch {
            content = withContext(Dispatchers.IO) {
                try {
                    NoteWidget.content(this@WidgetConfigActivity, Notes.get(this@WidgetConfigActivity).load(path))
                } catch (_: IOException) {
                    WidgetContent.Message(getString(R.string.widget_no_access), false)
                }
            }
            show()
        }
    }

    private fun save() {
        val context = applicationContext
        WidgetStore(context)[widgetId] = settings
        WidgetRefreshJob.schedule(context)
        val id = widgetId
        appScope.launch { NoteWidget.draw(context, id) }
        setResult(Activity.RESULT_OK, result())
        finish()
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

    companion object {
        private const val STATE = "settings"

        fun intent(context: Context, id: Int): Intent = Intent(context, WidgetConfigActivity::class.java)
            .setData(Uri.parse("poa:widget/$id/setup"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
