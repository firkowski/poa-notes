package app.poa.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import app.poa.R
import app.poa.core.FossifyImport
import app.poa.core.NoteNames
import app.poa.data.Notes
import app.poa.data.Prefs
import app.poa.data.WidgetStore
import app.poa.databinding.ActivitySettingsBinding
import app.poa.databinding.ItemSettingBinding
import app.poa.widget.NoteWidget
import app.poa.widget.WidgetConfigActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ThemedActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { Prefs(this) }

    private val pickExport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) import(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.folder.setOnClickListener {
            startActivity(
                Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_CHOOSE_FOLDER)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        binding.textSize.value = prefs.textSize.toFloat().coerceIn(binding.textSize.valueFrom, binding.textSize.valueTo)
        binding.textSizeValue.text = prefs.textSize.toString()
        binding.textSize.addOnChangeListener { _, value, _ ->
            prefs.textSize = value.toInt()
            binding.textSizeValue.text = prefs.textSize.toString()
        }
        binding.monospace.isChecked = prefs.monospace
        binding.monospace.setOnCheckedChangeListener { _, on -> prefs.monospace = on }
        binding.pitchBlack.isChecked = prefs.pitchBlack
        binding.pitchBlack.setOnCheckedChangeListener { _, on ->
            prefs.pitchBlack = on
            recreate()
        }
        binding.importFossify.isEnabled = Notes.get(this).isConfigured
        binding.importFossify.setOnClickListener { pickExport.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
        binding.version.text = getString(R.string.about, packageManager.getPackageInfo(packageName, 0).versionName)
    }

    override fun onStart() {
        super.onStart()
        val notes = Notes.get(this)
        binding.folderPath.text = if (notes.isConfigured) notes.vault().displayName else getString(R.string.not_chosen)
        showWidgets()
    }

    private fun showWidgets() {
        val store = WidgetStore(this)
        val widgets = NoteWidget.ids(this).toList().mapNotNull { id -> store[id]?.let { id to it } }
        binding.noWidgets.isVisible = widgets.isEmpty()
        binding.widgets.removeAllViews()
        for ((id, settings) in widgets) {
            val row = ItemSettingBinding.inflate(layoutInflater, binding.widgets, true)
            row.root.text = NoteNames.title(settings.path)
            row.root.setOnClickListener { startActivity(WidgetConfigActivity.intent(this, id)) }
        }
    }

    private fun import(uri: Uri) {
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    val json = contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                    val parsed = FossifyImport.parse(json) ?: return@runCatching getString(R.string.import_not_recognised)
                    val count = Notes.get(this@SettingsActivity).import(IMPORT_FOLDER, parsed.notes)
                    listOfNotNull(
                        resources.getQuantityString(R.plurals.import_done, count, count, IMPORT_FOLDER),
                        getString(R.string.import_locked, parsed.locked).takeIf { parsed.locked > 0 },
                        getString(R.string.import_linked, parsed.linkedFiles).takeIf { parsed.linkedFiles > 0 },
                    ).joinToString("\n\n")
                }.getOrElse { getString(R.string.import_failed) }
            }
            MaterialAlertDialogBuilder(this@SettingsActivity).setTitle(R.string.import_fossify).setMessage(message)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private companion object {
        const val IMPORT_FOLDER = "Fossify Notes"
    }
}
