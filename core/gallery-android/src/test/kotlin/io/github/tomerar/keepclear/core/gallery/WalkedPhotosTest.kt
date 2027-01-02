// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.gallery

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.file.FileGateway
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.GroupKey
import io.github.tomerar.keepclear.engine.classify.RiskChip
import io.github.tomerar.keepclear.engine.classify.Rules
import io.github.tomerar.keepclear.engine.gallery.FeatureRecord
import io.github.tomerar.keepclear.engine.gallery.FeatureVersion
import io.github.tomerar.keepclear.engine.gallery.GalleryAuthorization
import io.github.tomerar.keepclear.engine.gallery.GalleryFeatureStore
import io.github.tomerar.keepclear.engine.gallery.GalleryScope
import io.github.tomerar.keepclear.engine.gallery.GalleryScopeSource
import io.github.tomerar.keepclear.engine.gallery.PermissionEpoch
import io.github.tomerar.keepclear.engine.gallery.SourceKey
import io.github.tomerar.keepclear.engine.gallery.SourceVersion
import io.github.tomerar.keepclear.engine.gallery.StoreWrite
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.MediaSource
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.Source
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

/**
 * S10b: photos found by walking folders (All files access), from real files through the real scanner, the real guarded
 * reader and the coordinator. MediaStore is a table over the same files, so the two ways to see a phone can be compared.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalkedPhotosTest {
    @get:Rule val temp = TemporaryFolder()

    private lateinit var phone: Phone
    private val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private val scope = Scope()
    private val store = Store()

    @Before
    fun setUp() {
        phone = Phone(temp.newFolder("phone"))
        ShadowContentResolver.registerProviderInternal("media", phone)
    }

    private val checker: (Int, Int) -> Int = { x, y -> if ((x / 8 + y / 8) % 2 == 0) 220 - x else 30 + y }
    private val stripes: (Int, Int) -> Int = { x, _ -> if (x % 16 < 8) 240 else 15 }

    /** Three pictures of one scene, two of another, and one that looks like nothing else. */
    private fun library() {
        phone.add("DCIM/Camera/a.jpg", picture(checker))
        phone.add("Pictures/Saved/a (1).png", picture(checker, Bitmap.CompressFormat.PNG))
        phone.add("Download/a.jpg", picture(checker, quality = 80))
        phone.add("DCIM/Camera/b.png", picture(stripes, Bitmap.CompressFormat.PNG))
        phone.add("Download/b.jpg", picture(stripes))
        phone.add("Download/other.jpg", picture({ x, y -> (x * 3 + y * 5) % 256 }))
    }

    @Test
    fun `the same photos give the same groups with and without All files access`(): Unit = runBlocking {
        library()
        scope.scope = GalleryScope.FULL_IMAGES
        val media = compare(walk = false)
        scope.scope = GalleryScope.ALL_FILES
        val walked = compare(walk = true)
        assertEquals(6, media.counts.analysed)
        assertEquals(6, walked.counts.analysed)
        assertTrue(groups(media).size >= 2)
        assertEquals(groups(media), groups(walked))
        assertTrue("one photo is one item, however it was found", groups(walked).flatten().groupBy { it }.size <= 6)
        assertEquals(emptyMap<GallerySkip, Int>(), walked.counts.skipped)
        assertTrue("nothing was left out", !walked.partial)
    }

    @Test
    fun `a second comparison opens only the photo that changed`(): Unit = runBlocking {
        library()
        compare(walk = true)
        phone.opened.clear()
        assertEquals(6, compare(walk = true).counts.fromCache)
        assertEquals(emptyList<String>(), phone.opened)
        phone.replace("Download/b.jpg", picture(checker))
        val again = compare(walk = true)
        assertEquals(5, again.counts.fromCache)
        assertEquals(listOf("Download/b.jpg"), phone.opened)
    }

    @Test
    fun `P01 a photo replaced after the scan is not compared, whatever its size and date say`(): Unit = runBlocking {
        library()
        val items = scan(walk = true)
        val file = phone.file("Download/a.jpg")
        val time = file.lastModified()
        val other = ByteArray(file.length().toInt()) { 7 }
        // The same name, size and time, as a sync app can leave it; MediaStore hasn't looked again.
        assertTrue(file.renameTo(File(temp.root, "old")))
        file.writeBytes(other)
        assertTrue(file.setLastModified(time))
        phone.opened.clear()
        val result = compare(items)
        assertEquals(mapOf(GallerySkip.INACCESSIBLE to 1), result.counts.skipped)
        assertEquals(5, result.counts.analysed)
        assertTrue("it isn't even opened", "Download/a.jpg" !in phone.opened)
        assertTrue(groups(result).flatten().none { it == "Download/a.jpg" })
    }

    @Test
    fun `a photo replaced while it is being read is not compared`(): Unit = runBlocking {
        library()
        val items = scan(walk = true)
        phone.onOpen = { name ->
            if (name == "Download/a.jpg") {
                phone.onOpen = {}
                val file = phone.file(name)
                val time = file.lastModified()
                val bytes = file.readBytes()
                assertTrue(file.delete())
                // A file in between, so that the new one can't get the old one's number back.
                File(temp.root, "between").writeBytes(bytes)
                file.writeBytes(bytes)
                assertTrue(file.setLastModified(time))
            }
        }
        val result = compare(items)
        assertEquals(5, result.counts.analysed)
        assertEquals(1, result.counts.skipped.values.sum())
        assertTrue(groups(result).flatten().none { it == "Download/a.jpg" })
    }

    @Test
    fun `a photo whose row and file disagree is skipped and counted`(): Unit = runBlocking {
        library()
        phone.row("Download/a.jpg").size += 1
        phone.row("Download/b.jpg").seconds -= 5
        phone.row("DCIM/Camera/b.png").generation = 0
        val result = compare(walk = true)
        assertEquals(3, result.counts.analysed)
        assertEquals(mapOf(GallerySkip.INACCESSIBLE to 3), result.counts.skipped)
    }

    @Test
    fun `a row that leads to another file now is never read`(): Unit = runBlocking {
        library()
        val items = scan(walk = true)
        phone.row("Download/a.jpg").name = "Download/other.jpg"
        val result = compare(items)
        assertEquals(5, result.counts.analysed)
        assertEquals(1, phone.opened.count { it == "Download/other.jpg" })
    }

    @Test
    fun `the file's own time counts to the millisecond, the row's to the second`(): Unit = runBlocking {
        phone.add("Download/a.jpg", picture(checker), time = 1_700_000_000_123)
        val items = scan(walk = true)
        assertEquals(1_700_000_000_123, items.single().item.mtimeMillis)
        assertEquals(1, compare(items).counts.analysed)
        // Edited within the same second, to the same size: only the file itself tells.
        assertTrue(phone.file("Download/a.jpg").setLastModified(1_700_000_000_456))
        assertEquals(mapOf(GallerySkip.INACCESSIBLE to 1), compare(items).counts.skipped)
    }

    @Test
    fun `favourites, kept, protected, trashed and backup photos are never opened on the walked path`(): Unit =
        runBlocking {
            library()
            phone.add("WhatsApp/Databases/x.jpg", picture(checker))
            phone.add("Drive/backup/x.jpg", picture(checker))
            phone.row("DCIM/Camera/a.jpg").favourite = true
            phone.row("DCIM/Camera/b.png").trashed = true
            val kept = listOf("${phone.root}/Pictures/Saved")
            val items = scan(walk = true).map {
                if (it.item.path.endsWith("other.jpg")) it.copy(ruleId = Rules.USER_KEPT) else it
            }
            val result = compare(items) {
                GalleryExclusions(
                    ProtectedPaths(listOf("${phone.root}/WhatsApp/Databases")),
                    keptRoots = kept,
                    excludedRoots = listOf("${phone.root}/Drive"),
                )
            }
            assertEquals(setOf("Download/a.jpg", "Download/b.jpg"), phone.opened.toSet())
            assertEquals(
                mapOf(
                    GalleryExclusion.KEPT to 3,
                    GalleryExclusion.TRASHED to 1,
                    GalleryExclusion.PROTECTED to 1,
                    GalleryExclusion.EXCLUDED_LOCATION to 1,
                ),
                result.counts.excluded,
            )
        }

    @Test
    fun `P03 a photo that becomes a favourite after the scan is not compared`(): Unit = runBlocking {
        library()
        val items = scan(walk = true)
        phone.row("Download/a.jpg").favourite = true
        val result = compare(items)
        assertEquals(5, result.counts.analysed)
        assertTrue("Download/a.jpg" !in phone.opened)
    }

    @Test
    fun `a photo MediaStore doesn't know is counted and never claimed to be compared`(): Unit = runBlocking {
        library()
        phone.file("Download/unknown.JPG").writeBytes(picture(checker))
        phone.file("Download/notes.txt").writeText("not a picture")
        val result = compare(walk = true)
        assertEquals(6, result.counts.analysed)
        assertEquals(mapOf(GallerySkip.NO_READER to 1), result.counts.skipped)
        assertTrue(result.partial)
        assertTrue("Download/unknown.JPG" !in phone.opened)
    }

    @Test
    fun `damaged photos are skipped and the others are compared`(): Unit = runBlocking {
        library()
        val whole = picture(checker)
        phone.add("Download/cut.jpg", whole.copyOf(whole.size / 2))
        phone.add("Download/empty.jpg", ByteArray(0))
        val result = compare(walk = true)
        assertEquals(6, result.counts.analysed)
        assertEquals(mapOf(GallerySkip.DAMAGED to 1, GallerySkip.EMPTY to 1), result.counts.skipped)
    }

    @Test
    fun `a photo that says it is turned is compared the way it is seen`(): Unit = runBlocking {
        phone.add("Download/upright.jpg", JpegFixtures.oriented(1))
        phone.add("Download/turned.jpg", JpegFixtures.oriented(6))
        val result = compare(walk = true)
        assertEquals(2, result.counts.analysed)
        val hashes = store.rows.values.map { it.first.facts.dHash to it.first.facts.pHash }
        assertEquals("the same picture once it is turned", hashes[0], hashes[1])
    }

    @Test
    fun `without a way to look at the file itself nothing walked is read`(): Unit = runBlocking {
        library()
        val observation = MediaStoreObservation(resolver) { "store-v1" }
        val blind = MediaStoreGalleryReads(observation, guarded(observation))
        val result = GalleryCoordinator(store, blind.observer, blind.reader, scope)
            .start(GallerySnapshot("scan", scan(walk = true), true) { GalleryExclusions(ProtectedPaths()) })!!
        assertEquals(0, result.counts.analysed)
        assertEquals(emptyList<String>(), phone.opened)
    }

    @Test
    fun `access taken back during the comparison ends it, and its groups are gone`(): Unit = runBlocking {
        library()
        var opened = 0
        phone.onOpen = { if (++opened == 3) scope.scope = GalleryScope.NONE }
        val result = compare(walk = true)
        assertEquals(GalleryRunState.ACCESS_CHANGED, result.state)
        assertNull(result.grouping)
        assertEquals(3, opened)
        assertTrue("nothing of it is kept", store.rows.isEmpty())
    }

    private fun groups(result: GalleryProgress): Set<Set<String>> = result.grouping!!.groups.map { group ->
        group.version.members.map { phone.rows.getValue(it.key.ref.toLong()).name }.toSet()
    }.toSet()

    private suspend fun compare(walk: Boolean) = compare(scan(walk))

    private suspend fun compare(
        items: List<ClassifiedItem>,
        exclusions: () -> GalleryExclusions = { GalleryExclusions(ProtectedPaths()) },
    ): GalleryProgress {
        val files = FileGateway()
        val stat: suspend (KPath) -> Stat? = files::stat
        val observation = MediaStoreObservation(resolver, stat) { "store-v1" }
        val reads = MediaStoreGalleryReads(observation, guarded(observation))
        return GalleryCoordinator(store, reads.observer, reads.reader, scope)
            .start(GallerySnapshot("scan", items, true, exclusions))!!
    }

    /** Robolectric opens no provider's files by itself. */
    private fun guarded(observation: MediaStoreObservation) = GuardedMediaStillRead(resolver, observation) { uri ->
        ParcelFileDescriptor.AutoCloseInputStream(phone.openFile(uri, "r"))
    }

    /** What a real scan sees: the files and their rows, or the rows alone. */
    private suspend fun scan(walk: Boolean): List<ClassifiedItem> {
        val roots = if (walk) listOf(KPath.Local(phone.root)) else emptyList()
        val items = Scanner(FileGateway(), MediaSource { phone.mediaRows() }).scan(roots).toList()
            .filterIsInstance<ScanEvent.Batch>().flatMap { it.items }
        val expected = if (walk) Source.FILE_WALK else Source.MEDIA_STORE
        assertTrue(items.all { it.source == expected })
        return items.map(::classified)
    }

    private fun classified(item: ScanItem) = if ("/DCIM/Camera/" in item.path) {
        ClassifiedItem(item, Category.MOVE, "camera", GroupKey("camera"), RiskChip.MIGHT_BE_MEMORY)
    } else {
        ClassifiedItem(item, Category.REVIEW, "review", GroupKey("review"), RiskChip.UNKNOWN)
    }

    private fun picture(
        luminance: (Int, Int) -> Int,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG,
        quality: Int = 100,
    ): ByteArray {
        val width = 96
        val height = 72
        val pixels = IntArray(width * height) { i ->
            val v = luminance(i % width, i / width).coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val output = ByteArrayOutputStream()
        check(bitmap.compress(format, quality, output))
        bitmap.recycle()
        return output.toByteArray()
    }

    private class Row(val id: Long, var name: String, var size: Long, var seconds: Long, var generation: Long) {
        var favourite = false
        var trashed = false
        val mime get() = if (name.endsWith(".png")) "image/png" else "image/jpeg"
    }

    /** A MediaStore over real files: opening a row opens the file it names, as Android does. */
    private class Phone(private val dir: File) : ContentProvider() {
        val root: String = dir.canonicalPath
        val rows = linkedMapOf<Long, Row>()
        val opened = mutableListOf<String>()
        var onOpen: (String) -> Unit = {}
        private var generation = 1L

        fun file(name: String) = File(root, name).apply { parentFile!!.mkdirs() }

        fun row(name: String) = rows.values.single { it.name == name }

        fun add(name: String, bytes: ByteArray, time: Long = 1_700_000_000_000L + rows.size * 61_000) {
            val file = file(name)
            file.writeBytes(bytes)
            check(file.setLastModified(time))
            val id = 100L + rows.size
            rows[id] = Row(id, name, file.length(), file.lastModified() / 1_000, generation++)
        }

        fun replace(name: String, bytes: ByteArray) {
            val file = file(name)
            check(file.delete())
            file.writeBytes(bytes)
            val row = row(name)
            row.size = file.length()
            row.seconds = file.lastModified() / 1_000
            row.generation = generation++
        }

        fun mediaRows() = rows.values.map {
            MediaRow(
                it.id,
                VOLUME,
                "$root/${it.name}",
                it.size,
                it.seconds * 1_000,
                it.mime,
                it.favourite,
                it.trashed,
                it.generation,
            )
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor {
            val names = requireNotNull(projection)
            val cursor = MatrixCursor(names)
            val row = rows[ContentUris.parseId(uri)] ?: return cursor
            val values = mapOf<String, Any?>(
                MediaStore.MediaColumns._ID to row.id,
                MediaStore.MediaColumns.SIZE to row.size,
                MediaStore.MediaColumns.DATE_MODIFIED to row.seconds,
                MediaStore.MediaColumns.GENERATION_MODIFIED to row.generation,
                MediaStore.MediaColumns.IS_PENDING to 0,
                MediaStore.MediaColumns.IS_TRASHED to if (row.trashed) 1 else 0,
                MediaStore.MediaColumns.MIME_TYPE to row.mime,
                MediaStore.MediaColumns.IS_FAVORITE to if (row.favourite) 1 else 0,
                MediaStore.MediaColumns.DATA to "$root/${row.name}",
                MediaStore.MediaColumns.VOLUME_NAME to VOLUME,
            )
            return cursor.apply { addRow(names.map { values.getValue(it) }) }
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = query(uri, projection, null, null)

        override fun getType(uri: Uri): String? = rows[ContentUris.parseId(uri)]?.mime

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            check(mode == "r") { "a comparison only reads" }
            val row = rows[ContentUris.parseId(uri)] ?: throw FileNotFoundException()
            opened += row.name
            val descriptor = ParcelFileDescriptor.open(file(row.name), ParcelFileDescriptor.MODE_READ_ONLY)
            onOpen(row.name)
            return descriptor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("a comparison only reads")

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
            error("a comparison only reads")

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = error("a comparison only reads")
    }

    private class Scope : GalleryScopeSource {
        var scope = GalleryScope.ALL_FILES
            set(value) {
                field = value
                current = PermissionEpoch.advance(current, value)
            }
        private var current: GalleryAuthorization? = null

        override suspend fun current(): GalleryAuthorization =
            PermissionEpoch.advance(current, scope).also { current = it }
    }

    /** The Room store's contract: a record is found again only for the same version, in the same epoch. */
    private class Store : GalleryFeatureStore {
        val rows = linkedMapOf<SourceKey, Pair<FeatureRecord, Long>>()
        private var epoch = 0L

        override suspend fun get(
            source: SourceVersion,
            version: FeatureVersion,
            permissionEpoch: Long,
        ): FeatureRecord? = rows[source.key]?.takeIf { (record, e) ->
            record.source.copy(observationId = "o") == source.copy(observationId = "o") && e == permissionEpoch
        }?.let { FeatureRecord(source, version, it.first.facts) }

        override suspend fun put(record: FeatureRecord, permissionEpoch: Long): StoreWrite {
            if (permissionEpoch != epoch) return StoreWrite.STALE_EPOCH
            rows[record.source.key] = record to permissionEpoch
            return StoreWrite.STORED
        }

        override suspend fun beginEpoch(permissionEpoch: Long): StoreWrite {
            epoch = permissionEpoch
            rows.entries.removeAll { it.value.second != permissionEpoch }
            return StoreWrite.STORED
        }

        override suspend fun invalidate(key: SourceKey): StoreWrite = StoreWrite.STORED.also { rows.remove(key) }

        override suspend fun clear(): StoreWrite = StoreWrite.STORED.also { rows.clear() }
    }

    private companion object {
        const val VOLUME = "external_primary"
    }
}
