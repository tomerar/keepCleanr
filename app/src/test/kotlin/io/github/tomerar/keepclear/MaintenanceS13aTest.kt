// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * REV-16 (S13a): files the user picks. Only what was asked for is read, nothing a provider does breaks the screen, and
 * what can't be seen any more is gone from it (P04, P09, P14).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS13aTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Entry(var file: ChosenFile, var bytes: ByteArray)

    /** What the providers have, by address. [read] names every file whose content was opened. */
    private class Phone : ChosenSource {
        val files = LinkedHashMap<String, Entry>()
        val read = mutableListOf<String>()
        var failing: Exception? = null
        var whileReading: (String) -> Unit = {}

        fun put(
            uri: String,
            text: String,
            name: String = uri,
            at: Long? = 1_000_000,
            onPhone: Boolean = true,
            place: String? = "/storage/emulated/0/Download/$name",
        ) {
            val bytes = text.toByteArray()
            files[uri] = Entry(ChosenFile(uri, name, bytes.size.toLong(), at, place, onPhone), bytes)
        }

        override fun look(uri: String): ChosenFile? {
            failing?.let { throw it }
            return files[uri]?.file
        }

        override fun open(uri: String): InputStream {
            read += uri
            whileReading(uri)
            return ByteArrayInputStream(files[uri]?.bytes ?: throw FileNotFoundException(uri))
        }
    }

    private val phone = Phone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val chosen = ChosenFilesController(phone, scope, Dispatchers.Unconfined)
    private val ui get() = chosen.state.value

    @After
    fun tearDown() = scope.cancel()

    private fun names(files: List<ChosenFile>) = files.map { it.name }

    @Test
    fun `picked files are listed by size, and nothing of them is read before the tap`() {
        phone.put("a", "12345", "small.pdf")
        phone.put("b", "1234567890", "big.apk")
        phone.put("c", "54321", "same size.pdf")
        phone.files["d"] = Entry(ChosenFile("d", "no size.bin", null, null, null, true), ByteArray(0))
        chosen.add(listOf("a", "b", "c", "d", "a"))
        assertEquals(listOf("big.apk", "same size.pdf", "small.pdf", "no size.bin"), names(ui.files))
        assertEquals(20, ui.total.bytes)
        assertEquals(1, ui.unknownSizes)
        assertEquals(2, ui.comparable)
        assertEquals(emptyList<String>(), phone.read)
        chosen.compare()
        assertEquals("only the two that could be the same", setOf("a", "c"), phone.read.toSet())
        assertEquals("the same size isn't the same content", emptyList<SameFiles>(), ui.same)
        assertEquals(ChosenPhase.DONE, ui.phase)
    }

    @Test
    fun `files with the same content are found under any name`() {
        phone.put("a", "invoice", "invoice.pdf", at = 1_000_000)
        phone.put("b", "invoice", "copy of it.pdf", at = 9_000_000)
        phone.put("c", "another", "third.pdf")
        chosen.add(listOf("a"))
        chosen.add(listOf("b", "c"))
        chosen.compare()
        assertEquals(setOf("invoice.pdf", "copy of it.pdf"), names(ui.same.single().files).toSet())
        assertFalse(ui.same.single().maybeOne)
    }

    @Test
    fun `one file that Android shows in two places is never called two copies`() {
        // Its Downloads, Images and folders have addresses, names and dates of their own.
        phone.put("content://media/audio:7", "song", "The song", at = 1_700_000_123_000, place = null)
        phone.put("content://storage/primary:Download/s.mp3", "song", "s.mp3", at = 1_700_000_123_456)
        phone.put("content://media/image:1", "photo", "a.jpg", place = null)
        phone.put("content://media/image:2", "photo", "b.jpg", place = null)
        chosen.add(phone.files.keys.toList())
        chosen.compare()
        assertEquals(
            "only the ones from two places of the picker",
            mapOf("The song" to true, "a.jpg" to false),
            ui.same.associate { same -> same.files.minOf { it.name } to same.maybeOne },
        )
        chosen.forget()
        // Known to be in one place: listed once, and not as gone.
        phone.put("content://storage/home:cv.pdf", "cv", "cv.pdf")
        phone.put("content://storage/primary:Documents/cv.pdf", "cv", "cv.pdf")
        chosen.add(listOf("content://storage/home:cv.pdf", "content://storage/primary:Documents/cv.pdf"))
        assertEquals(1, ui.files.size)
        assertEquals(0, ui.gone)
    }

    @Test
    fun `a file of another app is listed and never read (P14)`() {
        phone.put("cloud", "invoice", "invoice.pdf", onPhone = false)
        phone.put("phone", "invoice", "copy.pdf")
        chosen.add(listOf("cloud", "phone"))
        assertEquals(1, ui.elsewhere)
        assertEquals(0, ui.comparable)
        chosen.compare()
        assertEquals(emptyList<String>(), phone.read)
    }

    @Test
    fun `what can't be seen any more is gone from the screen, and what is left stays (P09)`() {
        for (i in listOf("a", "b", "c")) phone.put(i, "same", "$i.pdf", at = i[0].code * 10_000L)
        chosen.add(listOf("a", "b", "c"))
        chosen.compare()
        val found = ui
        assertEquals(3, found.same.single().files.size)
        chosen.recheck()
        assertEquals("nothing changed, so the result stays", found, ui)

        phone.files.remove("b")
        chosen.recheck()
        assertEquals(listOf("a.pdf", "c.pdf"), names(ui.files))
        assertEquals(1, ui.gone)
        assertEquals("the old result had it in it", emptyList<SameFiles>(), ui.same)

        for (failure in listOf(SecurityException("taken back"), IllegalStateException("the provider's own"))) {
            phone.failing = null
            chosen.add(listOf("a", "c"))
            phone.failing = failure
            chosen.recheck()
            assertEquals(ChosenUi(gone = 2), ui)
        }
    }

    @Test
    fun `a file that changes or disappears while it is read is not called the same (P01)`() {
        for (i in listOf("a", "b", "c", "d")) phone.put(i, "same", "$i.pdf", at = i[0].code * 10_000L)
        chosen.add(listOf("a", "b", "c", "d"))
        phone.whileReading = {
            if (it == "b") phone.put("b", "diff", "b.pdf", at = 5)
            if (it == "c") phone.files.remove("c")
        }
        chosen.compare()
        assertEquals(setOf("a.pdf", "d.pdf"), names(ui.same.single().files).toSet())
        assertEquals(1, ui.skipped)
        assertEquals(1, ui.gone)
        assertEquals(setOf("a.pdf", "b.pdf", "d.pdf"), names(ui.files).toSet())
        assertEquals("shown as it is now", 5L, ui.files.single { it.uri == "b" }.modifiedAt)
    }

    @Test
    fun `stopping and leaving end it, and nothing comes back later`() {
        for (i in 1..4) phone.put("$i", "same", "$i.pdf", at = i * 10_000L)
        chosen.add(listOf("1", "2", "3", "4"))
        phone.whileReading = { if (phone.read.size == 2) chosen.stop() }
        chosen.compare()
        assertEquals(ChosenPhase.STOPPED, ui.phase)
        assertEquals("no file after the one that was open", 2, phone.read.size)
        phone.whileReading = { chosen.forget() }
        chosen.compare()
        assertEquals(ChosenUi(), ui)
        chosen.recheck()
        assertEquals("an empty list has nothing to look at", ChosenUi(), ui)
    }

    @Test
    fun `after the screen closes nothing in memory names a file that was on it (PR 108 review)`() {
        for (i in listOf("private-1", "private-2")) phone.put(i, "same", "$i.pdf")
        chosen.add(listOf("private-1"))
        chosen.compare()
        // Looking again remembers what was on the screen, and must forget it as well.
        chosen.add(listOf("private-2"))
        chosen.recheck()
        assertEquals(2, ui.files.size)
        chosen.forget()
        val held = ChosenFilesController::class.java.declaredFields.filter {
            it.name !in setOf("source", "scope", "io")
        }
            .associate { field ->
                field.isAccessible = true
                field.name to field.get(chosen)?.toString()
            }
        assertTrue("state" in held.keys.joinToString() && "asked" in held && "before" in held)
        for ((name, value) in held) assertFalse("$name: $value", value.orEmpty().contains("private"))
        assertNull("the finished work holds its files too", held["job"])
    }

    @Test
    fun `an empty answer of the picker changes nothing`() {
        phone.put("a", "x")
        chosen.add(listOf("a"))
        val before = ui
        chosen.add(emptyList())
        assertEquals(before, ui)
        chosen.add(listOf("not there"))
        assertEquals("one that can't be seen is said", before.copy(gone = 1), ui)
    }

    @Test
    fun `Android's own storage is asked, and only it counts as on the phone`() {
        val root = tmp.newFolder("phone")
        val file = File(root, "Download/חשבונית.pdf").apply { parentFile!!.mkdirs() }.also { it.writeText("12345") }
        file.setLastModified(1_700_000_000_000)
        val folders = FakePhoneFolders(mapOf("primary" to root))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = AndroidChosenSource(context)
        val uri = DocumentsContract.buildDocumentUri(FILES, "primary:Download/חשבונית.pdf")
        assertEquals(
            ChosenFile(
                uri.toString(),
                "חשבונית.pdf",
                5,
                1_700_000_000_000,
                "/storage/emulated/0/Download/חשבונית.pdf",
                onPhone = true,
            ),
            source.look(uri.toString()),
        )
        assertEquals("only asked about", emptyList<String>(), folders.touched)
        assertEquals("12345", source.open(uri.toString()).use { it.readBytes() }.decodeToString())

        ShadowContentResolver.registerProviderInternal("com.example.cloud", Cloud())
        val cloud = source.look("content://com.example.cloud/document/1")!!
        assertEquals("report.pdf", cloud.name)
        assertNull("it doesn't say", cloud.size)
        assertFalse(cloud.onPhone)
    }

    @Test
    fun `the picker is asked for files on the phone, and the access isn't kept`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ask = PickFiles().createIntent(context, PickFiles.ANY)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, ask.action)
        assertTrue(ask.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(ask.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertTrue(ask.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        val kept = Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertEquals(0, ask.flags and kept)
        assertEquals(emptyList<Any>(), context.contentResolver.persistedUriPermissions)
    }

    /** A provider of a cloud, with a document that has no content of its own. */
    private class Cloud : ContentProvider() {
        override fun onCreate() = true

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_FLAGS)).apply {
                addRow(arrayOf<Any?>("report.pdf", null, Document.FLAG_VIRTUAL_DOCUMENT))
            }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private companion object {
        const val FILES = "com.android.externalstorage.documents"
    }
}
