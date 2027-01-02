// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.tomerar.keepclear.backup.saf.SafTargets
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.restore.Restorer

/** MOVE-27 (S13b): the folder on the phone the user picked for a restore. */
data class RestoreFolder(val treeUri: String, val documentId: String, val path: String) {
    val name: String get() = path.substringAfterLast('/')

    /** Where the files go, as an absolute path; only said and given to the gallery's index, never written by. */
    val root: String get() = if (name.equals(Restorer.FOLDER_NAME, true)) path else "$path/${Restorer.FOLDER_NAME}"

    val kPath: KPath.Saf get() = KPath.Saf(treeUri, documentId)
}

/** Why a picked folder can't be used. */
enum class RestoreFolderProblem {
    /** In a cloud, in another app, or on another drive. */
    NOT_ON_PHONE,

    /** KeepClear's own trash, a messenger's folder, Android's, or a hidden one. */
    NOT_THIS_ONE,

    /** Android lets KeepClear look but not write there. */
    READ_ONLY,

    /** It was fine and isn't any more: the access was taken back, or the folder was removed. */
    GONE,
}

object RestoreFolders {
    sealed interface Check {
        data class Ok(val folder: RestoreFolder) : Check

        data class Refused(val problem: RestoreFolderProblem) : Check
    }

    private const val STORE = "restore_folder"
    private const val KEY = "uri"
    private const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /** Android's picker opens at Pictures: what is restored there shows in the gallery. */
    val START: Uri = DocumentsContract.buildDocumentUri(SafTargets.EXTERNAL_STORAGE, "primary:Pictures")

    /**
     * Only the phone's own storage ([phoneRoot]): a folder in a cloud isn't the phone, and for another drive neither
     * the free space nor the words on the screen would be right.
     */
    fun check(treeUri: String, authority: String?, docId: String, phoneRoot: String, kept: ProtectedPaths): Check {
        val volume = docId.substringBefore(':')
        val rel = docId.substringAfter(':', "").trim('/')
        val base = when {
            authority != SafTargets.EXTERNAL_STORAGE || ':' !in docId -> null
            volume == "primary" -> phoneRoot
            volume == "home" -> "$phoneRoot/Documents"
            else -> null
        } ?: return Check.Refused(RestoreFolderProblem.NOT_ON_PHONE)
        val path = if (rel.isEmpty()) base else "$base/$rel"
        val parts = path.removePrefix(phoneRoot).split('/').filter { it.isNotEmpty() }
        if (runCatching { KPath.Local(path) }.isFailure) return Check.Refused(RestoreFolderProblem.NOT_THIS_ONE)
        val own = RestoreFolder(treeUri, docId, path)
        val refused = parts.any { it.startsWith(".") } ||
            parts.firstOrNull().orEmpty().lowercase() in listOf("android", "whatsapp", "whatsapp business") ||
            kept.isProtected("${own.root}/x.jpg")
        return if (refused) Check.Refused(RestoreFolderProblem.NOT_THIS_ONE) else Check.Ok(own)
    }

    /** [check], and that Android lets KeepClear write there. Blocking; nothing is written. */
    fun open(context: Context, uri: Uri, phoneRoot: String, kept: ProtectedPaths): Check {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return Check.Refused(RestoreFolderProblem.NOT_ON_PHONE)
        val check = check(uri.toString(), uri.authority, docId, phoneRoot, kept)
        if (check !is Check.Ok) return check
        val flags = runCatching {
            context.contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(uri, docId),
                arrayOf(Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )?.use { if (it.moveToFirst()) it.getInt(0) else null }
        }.getOrNull() ?: return Check.Refused(RestoreFolderProblem.GONE)
        return if (flags and Document.FLAG_DIR_SUPPORTS_CREATE == 0) {
            Check.Refused(RestoreFolderProblem.READ_ONLY)
        } else {
            check
        }
    }

    /**
     * Keeps the access while a restore may run without KeepClear's screen. Written down first, so [letGo] also ends it
     * after the phone stopped KeepClear. An access KeepClear had before is another feature's, and stays.
     */
    fun hold(context: Context, folder: RestoreFolder) {
        letGo(context)
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.any { it.uri.toString() == folder.treeUri }) return
        MainThreadPolicy.settings {
            val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            store.edit(commit = true) { putString(KEY, folder.treeUri) }
        }
        runCatching { resolver.takePersistableUriPermission(folder.treeUri.toUri(), FLAGS) }
    }

    /** The restore is over: KeepClear doesn't keep the access to the folder. */
    fun letGo(context: Context) {
        val store = MainThreadPolicy.settings { context.getSharedPreferences(STORE, Context.MODE_PRIVATE) }
        val held = MainThreadPolicy.settings { store.getString(KEY, null) } ?: return
        runCatching { context.contentResolver.releasePersistableUriPermission(held.toUri(), FLAGS) }
        store.edit { remove(KEY) }
    }
}
