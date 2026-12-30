package app.poa.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

data class Stat(val modified: Long, val size: Long)

data class NoteFile(val path: String, val stat: Stat)

data class Listing(val notes: List<NoteFile>, val folders: List<String>)

/** The notes folder can't be reached at all: permission revoked, folder moved, storage locked. */
class VaultUnavailableException : IOException("Notes folder is not accessible")

/**
 * The one folder the user granted, through Android's Storage Access Framework. Notes are addressed
 * by path relative to it ("Lists/Shopping.md"), the same identity Syncthing and Obsidian use, so a
 * widget keeps working when Syncthing replaces the file underneath it.
 *
 * Only on-device storage is supported: its document ids are plain paths, so a note can be opened
 * directly instead of walking the tree. Everything here blocks; call it off the main thread.
 */
class Vault(context: Context, private val tree: Uri) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val rootId: String = DocumentsContract.getTreeDocumentId(tree)

    val displayName: String get() = rootId.substringAfter(':').ifEmpty { rootId }

    private fun id(path: String) = when {
        path.isEmpty() -> rootId
        rootId.endsWith(":") -> rootId + path
        else -> "$rootId/$path"
    }

    private fun uri(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id(path))

    private fun pathOf(document: Uri): String =
        DocumentsContract.getDocumentId(document).removePrefix(rootId).removePrefix("/")

    fun isAvailable(): Boolean = query("") != null

    /** Null when the file doesn't exist. */
    fun stat(path: String): Stat? = query(path) ?: run {
        if (!isAvailable()) throw VaultUnavailableException()
        null
    }

    private fun query(path: String): Stat? = try {
        resolver.query(uri(path), arrayOf(Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE), null as Bundle?, null)
            ?.use { if (it.moveToFirst()) Stat(it.getLong(0), it.getLong(1)) else null }
    } catch (_: IllegalArgumentException) {
        null // The provider's way of saying "no such file".
    } catch (_: SecurityException) {
        null
    }

    /** Null when the file doesn't exist; any other trouble throws, so it is never mistaken for a deletion. */
    fun read(path: String): ByteArray? {
        if (stat(path) == null) return null
        return try {
            resolver.openInputStream(uri(path))?.use { it.readBytes() } ?: throw IOException("Could not open $path")
        } catch (e: FileNotFoundException) {
            if (stat(path) == null) null else throw e
        }
    }

    /** Overwrites or creates [path]. Returns where it ended up. */
    fun write(path: String, bytes: ByteArray): String {
        val actual = if (stat(path) != null) path else create(path)
        val descriptor = resolver.openFileDescriptor(uri(actual), "wt") ?: throw IOException("Could not open $actual")
        descriptor.use {
            FileOutputStream(it.fileDescriptor).run {
                write(bytes)
                flush()
                try {
                    fd.sync()
                } catch (_: IOException) {
                    // Some storage refuses fsync; the data is written either way.
                }
            }
        }
        return actual
    }

    private fun create(path: String): String {
        val folder = path.substringBeforeLast('/', "")
        ensureFolder(folder)
        val created = DocumentsContract.createDocument(resolver, uri(folder), "text/markdown", path.substringAfterLast('/'))
            ?: throw IOException("Could not create $path")
        return pathOf(created)
    }

    fun ensureFolder(folder: String) {
        if (folder.isEmpty() || stat(folder) != null) return
        val parent = folder.substringBeforeLast('/', "")
        ensureFolder(parent)
        DocumentsContract.createDocument(resolver, uri(parent), Document.MIME_TYPE_DIR, folder.substringAfterLast('/'))
            ?: throw IOException("Could not create folder $folder")
    }

    /** Renames within the same folder. Returns the new path. */
    fun rename(path: String, newName: String): String {
        val renamed = DocumentsContract.renameDocument(resolver, uri(path), newName)
            ?: throw IOException("Could not rename $path")
        return pathOf(renamed)
    }

    fun delete(path: String) {
        if (!DocumentsContract.deleteDocument(resolver, uri(path))) throw IOException("Could not delete $path")
    }

    fun names(folder: String): List<String> {
        if (stat(folder) == null) return emptyList()
        return children(folder).map { it.name }
    }

    fun list(isNote: (String) -> Boolean): Listing {
        val notes = ArrayList<NoteFile>()
        val folders = ArrayList<String>()
        val queue = ArrayDeque(listOf(""))
        while (queue.isNotEmpty()) {
            val folder = queue.removeFirst()
            val prefix = if (folder.isEmpty()) "" else "$folder/"
            val found = try {
                children(folder)
            } catch (e: IOException) {
                if (folder.isEmpty()) throw e else continue // Removed while we were listing.
            }
            for (child in found) when {
                child.name.startsWith(".") -> Unit // .obsidian, .trash, .stfolder, .stversions, .git
                child.isFolder -> {
                    folders += prefix + child.name
                    queue += prefix + child.name
                }
                isNote(child.name) -> notes += NoteFile(prefix + child.name, child.stat)
            }
        }
        return Listing(notes, folders)
    }

    private class Child(val name: String, val isFolder: Boolean, val stat: Stat)

    private fun children(folder: String): List<Child> {
        val columns = arrayOf(
            Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE,
        )
        val cursor: Cursor? = try {
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id(folder)), columns, null as Bundle?, null)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        }
        cursor ?: throw VaultUnavailableException()
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val name = it.getString(0) ?: continue
                    add(Child(name, it.getString(1) == Document.MIME_TYPE_DIR, Stat(it.getLong(2), it.getLong(3))))
                }
            }
        }
    }

    companion object {
        private const val LOCAL_STORAGE = "com.android.externalstorage.documents"

        fun isSupported(tree: Uri) = tree.authority == LOCAL_STORAGE
    }
}
