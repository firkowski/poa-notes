package app.poa.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.poa.R
import app.poa.core.NoteNames
import app.poa.data.Listing
import app.poa.data.NoteFile
import app.poa.data.Notes
import app.poa.data.Prefs
import app.poa.data.Vault
import app.poa.databinding.ActivityMainBinding
import app.poa.databinding.DialogNewNoteBinding
import app.poa.databinding.ItemNoteBinding
import app.poa.widget.NoteWidget
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

class MainActivity : ThemedActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { Prefs(this) }
    private val notes by lazy { Notes.get(this) }
    private val adapter = NotesAdapter(::openRow, ::showRowMenu)
    private var listing = Listing(emptyList(), emptyList())
    private var folder = ""
    private var query = ""
    private var loading: Job? = null
    private var searching: Job? = null

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) useFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        folder = savedInstanceState?.getString("folder").orEmpty()

        binding.list.adapter = adapter
        binding.refresh.setOnRefreshListener { reload() }
        binding.add.setOnClickListener { newNote(checklist = false) }
        binding.chooseFolder.setOnClickListener { pickFolder.launch(null) }
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.toolbar.setOnMenuItemClickListener(::onMenu)
        setUpSearch()

        val upFolder = onBackPressedDispatcher.addCallback(this, enabled = false) {
            folder = NoteNames.folder(folder)
            show()
        }
        onFolderShown = { upFolder.isEnabled = folder.isNotEmpty() && query.isEmpty() }
        if (savedInstanceState == null) handle(intent)
    }

    private var onFolderShown: () -> Unit = {}

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("folder", folder)
    }

    override fun onStart() {
        super.onStart()
        reload()
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            ACTION_CHOOSE_FOLDER -> pickFolder.launch(null)
            ACTION_NEW_NOTE, ACTION_NEW_CHECKLIST, Intent.ACTION_SEND -> {
                if (!notes.isConfigured) {
                    Snackbar.make(binding.root, R.string.choose_folder_first, Snackbar.LENGTH_LONG).show()
                    return
                }
                if (intent.action == Intent.ACTION_SEND) receiveShared(intent)
                else newNote(checklist = intent.action == ACTION_NEW_CHECKLIST)
            }
        }
    }

    private fun receiveShared(intent: Intent) {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(60)
        create(intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: firstLine, text)
    }

    private fun useFolder(uri: Uri) {
        if (!Vault.isSupported(uri)) {
            MaterialAlertDialogBuilder(this).setMessage(R.string.folder_not_local)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val previous = prefs.folder
        contentResolver.takePersistableUriPermission(uri, access)
        prefs.folder = uri
        if (previous != null && previous != uri) {
            try {
                contentResolver.releasePersistableUriPermission(previous, access)
            } catch (_: SecurityException) {
                // Already revoked in system settings.
            }
        }
        folder = ""
        reload()
        lifecycleScope.launch(Dispatchers.IO) { NoteWidget.refresh(applicationContext) }
    }

    private fun reload() {
        binding.setup.isVisible = !notes.isConfigured
        binding.content.isVisible = notes.isConfigured
        binding.add.isVisible = notes.isConfigured
        binding.toolbar.menu.setGroupVisible(R.id.needs_folder, notes.isConfigured)
        if (!notes.isConfigured) return
        loading?.cancel()
        loading = lifecycleScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { notes.list() } }
            if (!isActive) return@launch
            binding.refresh.isRefreshing = false
            result.onSuccess {
                listing = it
                while (folder.isNotEmpty() && folder !in it.folders) folder = NoteNames.folder(folder)
                show()
            }.onFailure {
                listing = Listing(emptyList(), emptyList())
                adapter.submitList(emptyList())
                binding.empty.isVisible = true
                binding.empty.setText(R.string.folder_unavailable)
                Snackbar.make(binding.root, R.string.folder_unavailable, Snackbar.LENGTH_INDEFINITE)
                    .setAnchorView(binding.add)
                    .setAction(R.string.choose_folder) { pickFolder.launch(null) }.show()
            }
        }
    }

    private fun show() {
        onFolderShown()
        binding.toolbar.title = if (folder.isEmpty()) getString(R.string.app_name) else folder.substringAfterLast('/')
        if (folder.isEmpty()) binding.toolbar.navigationIcon = null
        else binding.toolbar.setNavigationIcon(R.drawable.ic_back)
        if (query.isNotEmpty()) return search()

        val collator = Collator.getInstance()
        val folders = listing.folders.filter { NoteNames.folder(it) == folder }
            .sortedWith { a, b -> collator.compare(a, b) }
            .map { path -> Row.Folder(path, listing.notes.count { it.path.startsWith("$path/") }) }
        val files = listing.notes.filter { NoteNames.folder(it.path) == folder }
            .sortedWith(
                if (prefs.sortByName) Comparator { a, b -> collator.compare(a.path, b.path) }
                else compareByDescending { it.stat.modified },
            ).map { Row.Note(it, null) }
        showRows(folders + files, R.string.no_notes)
    }

    private fun showRows(rows: List<Row>, emptyText: Int) {
        adapter.submitList(rows)
        binding.empty.isVisible = rows.isEmpty()
        binding.empty.setText(emptyText)
    }

    private fun setUpSearch() {
        val item = binding.toolbar.menu.findItem(R.id.search)
        val view = item.actionView as SearchView
        view.queryHint = getString(R.string.search_notes)
        view.maxWidth = Int.MAX_VALUE
        view.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(text: String) = true.also { view.clearFocus() }
            override fun onQueryTextChange(text: String): Boolean {
                query = text.trim()
                searching?.cancel()
                if (notes.isConfigured) show()
                return true
            }
        })
    }

    private fun search() {
        searching?.cancel()
        val wanted = query
        val files = listing.notes
        searching = lifecycleScope.launch {
            delay(150)
            val hits = withContext(Dispatchers.IO) { runCatching { notes.search(wanted, files) { isActive } }.getOrNull() }
            if (hits != null) showRows(hits.map { Row.Note(it.file, it.snippet) }, R.string.nothing_found)
        }
    }

    private fun onMenu(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.sort -> {
                prefs.sortByName = !prefs.sortByName
                item.setTitle(if (prefs.sortByName) R.string.sort_by_modified else R.string.sort_by_name)
                show()
            }
            R.id.settings -> startActivity(Intent(this, SettingsActivity::class.java))
        }
        return true
    }

    private fun openRow(row: Row) = when (row) {
        is Row.Folder -> {
            folder = row.path
            show()
        }
        is Row.Note -> startActivity(EditorActivity.intent(this, row.file.path))
    }

    private fun showRowMenu(anchor: View, row: Row): Boolean {
        if (row !is Row.Note) return false
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.rename)
            menu.add(0, 2, 1, R.string.delete)
            setOnMenuItemClickListener {
                if (it.itemId == 1) renameNote(notes, row.file.path) { reload() }
                else deleteNote(notes, row.file.path) { reload() }
                true
            }
        }.show()
        return true
    }

    private fun newNote(checklist: Boolean) {
        val form = DialogNewNoteBinding.inflate(layoutInflater)
        if (checklist) form.type.check(R.id.type_checklist)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(R.string.new_note).setView(form.root)
            .setPositiveButton(R.string.create, null).setNegativeButton(android.R.string.cancel, null).create()
        fun submit() {
            val text = if (form.type.checkedButtonId == R.id.type_checklist) "- [ ] " else ""
            create(form.input.text.toString(), text)
            dialog.dismiss()
        }
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() } }
        form.input.onSubmit(::submit)
        dialog.showWithKeyboard(form.input)
    }

    private fun create(title: String, text: String) {
        val into = folder
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { notes.create(into, title, text) } }
                .onSuccess { startActivity(EditorActivity.intent(this@MainActivity, it, edit = true)) }
                .onFailure { Snackbar.make(binding.root, R.string.save_failed, Snackbar.LENGTH_LONG).show() }
        }
    }

    companion object {
        const val ACTION_NEW_NOTE = "app.poa.NEW_NOTE"
        const val ACTION_NEW_CHECKLIST = "app.poa.NEW_CHECKLIST"
        const val ACTION_CHOOSE_FOLDER = "app.poa.CHOOSE_FOLDER"
    }
}

private sealed interface Row {
    data class Folder(val path: String, val count: Int) : Row
    data class Note(val file: NoteFile, val snippet: String?) : Row
}

private class NotesAdapter(
    private val onClick: (Row) -> Unit,
    private val onLongClick: (View, Row) -> Boolean,
) : ListAdapter<Row, NotesAdapter.Holder>(Diff) {

    class Holder(val binding: ItemNoteBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): Holder {
        val inflater = android.view.LayoutInflater.from(parent.context)
        return Holder(ItemNoteBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        val row: Row = getItem(position)
        val context = root.context
        when (row) {
            is Row.Folder -> {
                icon.setImageResource(R.drawable.ic_folder)
                title.text = row.path.substringAfterLast('/')
                subtitle.text = context.resources.getQuantityString(R.plurals.note_count, row.count, row.count)
            }
            is Row.Note -> {
                val path = row.file.path
                val conflict = NoteNames.isSyncConflict(path)
                icon.setImageResource(if (conflict) R.drawable.ic_conflict else R.drawable.ic_note)
                title.text = NoteNames.title(path)
                val place = NoteNames.folder(path).takeIf { row.snippet != null && it.isNotEmpty() }
                subtitle.text = listOfNotNull(
                    context.getString(R.string.sync_conflict).takeIf { conflict },
                    place,
                    row.snippet?.takeIf { it.isNotEmpty() } ?: context.relativeTime(row.file.stat.modified),
                ).joinToString(" · ")
            }
        }
        root.setOnClickListener { onClick(row) }
        root.setOnLongClickListener { onLongClick(it, row) }
    }

    private object Diff : DiffUtil.ItemCallback<Row>() {
        private fun key(row: Row) = if (row is Row.Note) row.file.path else "${(row as Row.Folder).path}/"
        override fun areItemsTheSame(a: Row, b: Row) = key(a) == key(b)
        override fun areContentsTheSame(a: Row, b: Row) = a == b
    }
}
