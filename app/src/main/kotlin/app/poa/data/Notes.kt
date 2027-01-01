package app.poa.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import app.poa.core.Editing
import app.poa.core.ImportedNote
import app.poa.core.NoteNames
import app.poa.core.NoteText
import app.poa.core.SavePlan
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

sealed interface Loaded {
    data class Note(val text: String, val stat: Stat?) : Loaded
    data object Missing : Loaded
    data object NotText : Loaded
    data object TooLarge : Loaded
}

/**
 * The state after a save. [text] is what the file now holds, which differs from what was asked for
 * when changes from another device were merged in. [conflictCopy] is set when they couldn't be.
 */
data class Saved(val text: String, val stat: Stat?, val conflictCopy: String? = null, val gone: Boolean = false)

data class SearchHit(val file: NoteFile, val snippet: String)

/**
 * All reading and writing of notes. The files are the only source of truth: there is no database to
 * drift out of step with what Syncthing delivers. One lock covers every write, so the editor and a
 * tick in a widget can't interleave. Everything blocks; call it off the main thread.
 */
class Notes private constructor(private val context: Context) {
    private val prefs = Prefs(context)
    private val lock = Any()
    private val journal = AtomicFile(File(context.filesDir, "pending-write.json"))
    private var journalChecked = false
    private val searchable = ConcurrentHashMap<String, Pair<Stat, String>>()

    /** Called with the path of every note this app writes. */
    var onChanged: (Set<String>) -> Unit = {}

    val isConfigured get() = prefs.folder != null

    fun vault(): Vault = Vault(context, prefs.folder ?: throw VaultUnavailableException())

    fun list(): Listing = vault().list(NoteNames::isNote)

    fun load(path: String): Loaded = synchronized(lock) {
        val vault = vault()
        recover(vault)
        val stat = vault.stat(path) ?: return Loaded.Missing
        if (stat.size > MAX_BYTES) return Loaded.TooLarge
        val bytes = vault.read(path) ?: return Loaded.Missing
        val note = NoteText.decode(bytes) ?: return Loaded.NotText
        Loaded.Note(note.text, stat)
    }

    /**
     * Brings the file and the editor together. [base] is the text both sides last agreed on, [mine]
     * what the editor holds now. Also used with no local changes, to pick up new text from disk.
     */
    fun sync(path: String, base: String, mine: String): Saved = synchronized(lock) {
        val vault = vault()
        recover(vault)
        // Re-read right before writing. Should Syncthing still slip in between, it notices that the
        // file isn't the one it knew and makes its own .sync-conflict copy.
        val disk = vault.read(path)?.let { NoteText.decode(it) ?: throw IOException("Not a text file") }
        when (val plan = SavePlan.decide(base, mine, disk?.text)) {
            is SavePlan.Nothing -> Saved(plan.text, statOf(vault, path, plan.text))
            is SavePlan.Write -> {
                write(vault, path, (disk ?: NoteText("")).encode(plan.text))
                Saved(plan.text, statOf(vault, path, plan.text))
            }
            is SavePlan.KeepBoth -> {
                val copy = freePath(vault, NoteNames.folder(path), "${NoteNames.title(path)} (conflict ${stamp()})")
                // The other device's version is made safe first, only then is it replaced.
                write(vault, copy, disk!!.encode(plan.theirs))
                write(vault, path, disk.encode(plan.mine))
                Saved(plan.mine, statOf(vault, path, plan.mine), conflictCopy = copy)
            }
            SavePlan.Gone -> Saved(mine, null, gone = true)
        }
    }

    /**
     * The file's date and size, provided it still holds [text]. If another device got in between, null:
     * otherwise its change would pass for one the editor already knows about.
     */
    private fun statOf(vault: Vault, path: String, text: String): Stat? {
        val stat = vault.stat(path)
        return stat.takeIf { vault.read(path)?.let(NoteText::decode)?.text == text }
    }

    /** Flips a task shown as [source] on [line]. False if it isn't there any more. */
    fun toggleTask(path: String, line: Int, source: String): Boolean = synchronized(lock) {
        val vault = vault()
        recover(vault)
        val note = NoteText.decode(vault.read(path) ?: return false) ?: return false
        val changed = Editing.toggleTaskLine(note.text, line, source) ?: return false
        write(vault, path, note.encode(changed))
        true
    }

    /** Adds an open task, see [Editing.addTask]. False if the note isn't there any more. */
    fun addTask(path: String, title: String): Boolean = synchronized(lock) {
        val vault = vault()
        recover(vault)
        val note = NoteText.decode(vault.read(path) ?: return false) ?: return false
        write(vault, path, note.encode(Editing.addTask(note.text, title) ?: return false))
        true
    }

    /** Creates a note and returns its path; an existing one is never overwritten. */
    fun create(folder: String, title: String, text: String): String = synchronized(lock) {
        val vault = vault()
        recover(vault)
        write(vault, freePath(vault, folder, NoteNames.sanitize(title) ?: "Untitled"), text.toByteArray())
    }

    fun import(folder: String, notes: List<ImportedNote>): Int {
        notes.forEach { create(folder, it.title, it.markdown) }
        return notes.size
    }

    /** Null if another note already has that name. */
    fun rename(path: String, title: String): String? = synchronized(lock) {
        val vault = vault()
        recover(vault)
        val name = (NoteNames.sanitize(title) ?: return null) + NoteNames.EXTENSION
        val current = path.substringAfterLast('/')
        if (name == current) return path
        val onlyCase = name.equals(current, ignoreCase = true)
        if (!onlyCase && vault.names(NoteNames.folder(path)).any { it.equals(name, ignoreCase = true) }) return null
        // Storage ignores case, so "todo" → "Todo" has to take a detour.
        val from = if (onlyCase) vault.rename(path, name.removeSuffix(NoteNames.EXTENSION) + " ~${NoteNames.EXTENSION}") else path
        val renamed = vault.rename(from, name)
        WidgetStore(context).moveNote(path, renamed)
        val reading = prefs.isReading(path)
        prefs.setReading(path, false)
        prefs.setReading(renamed, reading)
        onChanged(setOf(path, renamed))
        renamed
    }

    /** Moves the note to the vault's `.trash`, where Obsidian keeps deleted notes too. */
    fun trash(path: String) = synchronized(lock) {
        val vault = vault()
        recover(vault)
        val bytes = vault.read(path) ?: return@synchronized
        vault.write(freePath(vault, TRASH, NoteNames.title(path)), bytes)
        vault.delete(path)
        prefs.setReading(path, false)
        onChanged(setOf(path))
    }

    /** Every note containing all words of [query] in its title or text; title matches come first. */
    fun search(query: String, files: List<NoteFile>, isActive: () -> Boolean): List<SearchHit> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val vault = vault()
        val hits = ArrayList<Pair<Boolean, SearchHit>>()
        for (file in files) {
            if (!isActive()) return emptyList()
            val title = NoteNames.title(file.path).lowercase()
            val text = searchableText(vault, file)
            val lower = text.lowercase()
            if (!words.all { it in title || it in lower }) continue
            val at = words.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
            val from = (at - 30).coerceIn(0, text.length)
            val snippet = text.substring(from, minOf(text.length, from + 140)).replace(Regex("\\s+"), " ").trim()
            hits += words.all { it in title } to SearchHit(file, if (from > 0) "…$snippet" else snippet)
        }
        return hits.sortedByDescending { it.first }.map { it.second }
    }

    private fun searchableText(vault: Vault, file: NoteFile): String {
        searchable[file.path]?.let { (stat, text) -> if (stat == file.stat) return text }
        val text = if (file.stat.size > MAX_BYTES) "" else try {
            vault.read(file.path)?.let(NoteText::decode)?.text.orEmpty()
        } catch (e: IOException) {
            Log.w(TAG, "Could not read a note while searching", e)
            return ""
        }
        searchable[file.path] = file.stat to text
        return text
    }

    private fun freePath(vault: Vault, folder: String, title: String): String =
        NoteNames.join(folder, NoteNames.unique(title, vault.names(folder)) + NoteNames.EXTENSION)

    /**
     * Writing truncates the file first, so being killed halfway would leave a damaged note for
     * Syncthing to spread. The new content is therefore parked in private storage until it's done.
     */
    private fun write(vault: Vault, path: String, bytes: ByteArray): String {
        val entry = JSONObject().put("folder", prefs.folder.toString()).put("path", path).put("content", String(bytes, Charsets.UTF_8)).toString()
        val out = journal.startWrite()
        try {
            out.write(entry.toByteArray())
            journal.finishWrite(out)
        } catch (e: IOException) {
            journal.failWrite(out)
            throw e
        }
        val actual = vault.write(path, bytes)
        journal.delete()
        onChanged(setOf(actual))
        return actual
    }

    private fun recover(vault: Vault) {
        if (journalChecked) return
        if (!journal.baseFile.exists()) {
            journalChecked = true
            return
        }
        if (!vault.isAvailable()) throw VaultUnavailableException()
        val entry = try {
            JSONObject(String(journal.readFully()))
        } catch (e: Exception) {
            Log.w(TAG, "Discarding an unreadable pending write", e)
            null
        }
        if (entry != null && entry.optString("folder") == prefs.folder.toString()) {
            val path = entry.getString("path")
            val wanted = entry.getString("content").toByteArray()
            val disk = vault.read(path)
            when {
                disk != null && disk.contentEquals(wanted) -> Unit
                // Cut off partway: finish the job.
                disk == null || (disk.size < wanted.size && disk.indices.all { disk[it] == wanted[it] }) ->
                    vault.write(path, wanted)
                // Something newer is there. Keep it, and keep ours beside it.
                else -> vault.write(
                    freePath(vault, NoteNames.folder(path), "${NoteNames.title(path)} (recovered ${stamp()})"), wanted,
                )
            }
        }
        journal.delete()
        journalChecked = true
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.ROOT).format(Date())

    companion object {
        private const val TAG = "Notes"
        private const val TRASH = ".trash"
        const val MAX_BYTES = 1_000_000L

        @Volatile private var instance: Notes? = null

        fun get(context: Context): Notes = instance ?: synchronized(this) {
            instance ?: Notes(context.applicationContext).also { instance = it }
        }
    }
}
