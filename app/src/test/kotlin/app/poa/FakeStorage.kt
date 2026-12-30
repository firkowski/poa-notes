package app.poa

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import app.poa.data.Prefs
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** Stands in for Android's own storage provider: path-based ids, and the same errors for missing files. */
class FakeStorage : DocumentsProvider() {
    override fun onCreate() = true

    private fun file(id: String) = File(root, id.removePrefix("primary:"))
    private fun id(file: File) = "primary:" + file.relativeTo(root).path

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(arrayOf("root_id"))

    private fun MatrixCursor.add(file: File) {
        val row = newRow()
        for (column in columnNames) row.add(
            when (column) {
                Document.COLUMN_DISPLAY_NAME -> file.name
                Document.COLUMN_MIME_TYPE -> if (file.isDirectory) Document.MIME_TYPE_DIR else "text/markdown"
                Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                Document.COLUMN_SIZE -> file.length()
                else -> null
            },
        )
    }

    override fun queryDocument(id: String, projection: Array<String>): Cursor {
        if (!file(id).exists()) throw FileNotFoundException(id)
        return MatrixCursor(projection).apply { add(file(id)) }
    }

    override fun queryChildDocuments(id: String, projection: Array<String>, sort: String?): Cursor =
        MatrixCursor(projection).apply { (file(id).listFiles() ?: throw FileNotFoundException(id)).forEach { add(it) } }

    override fun isChildDocument(parent: String, child: String): Boolean {
        if (!file(child).exists()) throw IllegalArgumentException("Failed to determine if $child is child of $parent")
        return file(child).startsWith(file(parent))
    }

    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        failWrites?.let { if (mode.contains('w')) it(file(id)) }
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parent: String, mime: String, name: String): String {
        val file = File(file(parent), name)
        check(!file.exists()) { "The app should never create over an existing file" }
        if (mime == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile()
        return id(file)
    }

    override fun renameDocument(id: String, name: String): String {
        val target = File(file(id).parentFile, name)
        // Shared storage ignores case, unlike the disk this test runs on.
        check(target.parentFile!!.list()!!.none { it.equals(name, ignoreCase = true) }) { "$name exists" }
        file(id).renameTo(target)
        return id(target)
    }

    override fun deleteDocument(id: String) {
        file(id).delete()
    }

    companion object {
        lateinit var root: File
        var failWrites: ((File) -> Unit)? = null
        private const val AUTHORITY = "com.android.externalstorage.documents"

        /** Sets up an empty vault, already granted to the app, and returns its folder. */
        fun install(folder: File): File {
            root = folder
            failWrites = null
            val info = android.content.pm.ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            }
            Robolectric.buildContentProvider(FakeStorage::class.java).create(info)
            val vault = File(folder, "Documents/Vault").apply { mkdirs() }
            val tree: Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Documents/Vault")
            Prefs(ApplicationProvider.getApplicationContext()).folder = tree
            return vault
        }
    }
}
