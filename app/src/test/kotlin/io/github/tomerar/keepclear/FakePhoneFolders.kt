// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.FileNotFoundException

/**
 * Android's own folders behind its picker, for tests: the same authority and document ids ("primary:Pictures/x"), on
 * temporary folders. [volumes] are the phone's storage and drives by their id. [denied] folders answer as after "Stop
 * using this folder", [readOnly] ones can only be looked at.
 */
class FakePhoneFolders(private val volumes: Map<String, File>) : DocumentsProvider() {
    val denied = mutableSetOf<String>()
    val readOnly = mutableSetOf<String>()

    /** Every document that was opened, made, renamed or deleted, in order. */
    val touched = mutableListOf<String>()

    /** Every folder that was listed, in order. */
    val listed = mutableListOf<String>()

    /** Called with the kind and id of every change before it happens. */
    var before: (String, String) -> Unit = { _, _ -> }

    init {
        val info = ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        attachInfo(ApplicationProvider.getApplicationContext(), info)
        val front = AskedTheOldWay(this).apply { attachInfo(ApplicationProvider.getApplicationContext(), info) }
        ShadowContentResolver.registerProviderInternal(AUTHORITY, front)
    }

    /** Robolectric asks providers with the query of old Androids, which a DocumentsProvider doesn't answer. */
    private class AskedTheOldWay(private val real: DocumentsProvider) : ContentProvider() {
        override fun onCreate() = true

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? =
            real.query(u, p, Bundle.EMPTY, null)

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = real.call(method, arg, extras)

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = real.openFile(uri, mode)

        override fun getType(uri: Uri): String? = real.getType(uri)

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    fun tree(docId: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, docId)

    private fun file(id: String): File {
        if (denied.any { id == it || id.startsWith("$it/") }) throw SecurityException("no access to $id")
        val root = volumes[id.substringBefore(':')] ?: throw FileNotFoundException(id)
        return File(root, id.substringAfter(':'))
    }

    private fun change(kind: String, id: String) {
        before(kind, id)
        file(id)
        if (readOnly.any { id == it || id.startsWith("$it/") }) throw SecurityException("read-only")
        touched += "$kind $id"
    }

    private fun child(parent: String, name: String) = if (parent.endsWith(":")) "$parent$name" else "$parent/$name"

    private fun MatrixCursor.row(id: String, f: File) {
        val fixed = readOnly.any { id == it || id.startsWith("$it/") }
        newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, f.name)
            .add(Document.COLUMN_MIME_TYPE, if (f.isDirectory) Document.MIME_TYPE_DIR else "image/jpeg")
            .add(Document.COLUMN_SIZE, f.length()).add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            .add(
                Document.COLUMN_FLAGS,
                if (fixed) 0 else Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_RENAME,
            )
    }

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(COLUMNS)

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val f = file(documentId)
        if (!f.exists()) throw FileNotFoundException(documentId)
        return MatrixCursor(COLUMNS).apply { row(documentId, f) }.only(projection)
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sort: String?): Cursor {
        listed += parentDocumentId
        val names = file(parentDocumentId).list() ?: throw FileNotFoundException(parentDocumentId)
        return MatrixCursor(COLUMNS).apply {
            names.sorted().forEach { child(parentDocumentId, it).let { id -> row(id, file(id)) } }
        }.only(projection)
    }

    private fun MatrixCursor.only(projection: Array<out String>?): Cursor {
        val columns = projection ?: return this
        val out = MatrixCursor(columns)
        while (moveToNext()) out.addRow(columns.map { getString(getColumnIndexOrThrow(it)) })
        return out
    }

    /** As Android's: it doesn't answer "no" about a file that isn't there. */
    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        for (id in listOf(parentDocumentId, documentId)) {
            if (file(id).exists()) continue
            throw IllegalArgumentException(
                "Failed to determine if $documentId is child of $parentDocumentId: " +
                    "java.io.FileNotFoundException: Missing file for $id",
            )
        }
        return documentId == parentDocumentId || documentId.startsWith(child(parentDocumentId, ""))
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if ('w' in mode) change("write", documentId)
        return ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val id = child(parentDocumentId, displayName)
        change("create", id)
        val f = file(id)
        check(if (mimeType == Document.MIME_TYPE_DIR) f.mkdir() else f.createNewFile()) { "can't make $id" }
        return id
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        change("rename", documentId)
        val to = child(documentId.substringBeforeLast('/'), displayName)
        check(!file(to).exists() && file(documentId).renameTo(file(to))) { "can't rename $documentId" }
        return to
    }

    override fun findDocumentPath(parentDocumentId: String?, childDocumentId: String): DocumentsContract.Path {
        val top = parentDocumentId ?: childDocumentId.substringBefore(':') + ":"
        val ids = ArrayDeque(listOf(childDocumentId))
        while (ids.first() != top) {
            val id = ids.first()
            ids.addFirst(if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":")
        }
        return DocumentsContract.Path(if (parentDocumentId == null) "root" else null, ids.toList())
    }

    override fun deleteDocument(documentId: String) {
        change("delete", documentId)
        check(file(documentId).delete()) { "can't delete $documentId" }
    }

    companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )
    }
}
