// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.tomerar.keepclear.engine.scan.inventory.AccessScope
import io.github.tomerar.keepclear.engine.scan.inventory.MediaChanges
import io.github.tomerar.keepclear.engine.scan.inventory.MediaReader
import io.github.tomerar.keepclear.engine.scan.inventory.MediaReading
import io.github.tomerar.keepclear.engine.scan.inventory.SourceDelta
import io.github.tomerar.keepclear.engine.scan.inventory.SourceId
import io.github.tomerar.keepclear.engine.scan.inventory.SourceState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** M3 DoD: MediaStore seeding test (runs on the CI emulators). Uses only items this app owns. */
@RunWith(AndroidJUnit4::class)
class MediaStoreSourceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = mutableListOf<android.net.Uri>()

    @After
    fun cleanUp() {
        created.forEach { resolver.delete(it, null, null) }
    }

    private fun insertImage(name: String, bytes: Int): android.net.Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/KeepClearTest")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)!!
        created += uri
        resolver.openOutputStream(uri)!!.use { it.write(ByteArray(bytes) { i -> i.toByte() }) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    @Test
    fun seededImagesAreFoundWithSizeFavouriteAndTrashState(): Unit = runBlocking {
        val plain = insertImage("kc_plain_${System.nanoTime()}.jpg", 1234)
        val fav = insertImage("kc_fav_${System.nanoTime()}.jpg", 2345)
        val trashed = insertImage("kc_trash_${System.nanoTime()}.jpg", 3456)
        resolver.update(fav, ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, null, null)
        resolver.update(trashed, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null)

        val rows = MediaStoreSource(resolver).query(null).filter { "KeepClearTest" in it.path }
        val byId = rows.associateBy { it.id }
        val p = byId.getValue(plain.lastPathSegment!!.toLong())
        assertEquals(1234L, p.size)
        assertTrue(p.path.contains("Pictures/KeepClearTest/"))
        assertTrue(byId.getValue(fav.lastPathSegment!!.toLong()).isFavorite)
        assertTrue(byId.getValue(trashed.lastPathSegment!!.toLong()).isTrashed)
    }

    @Test
    fun incrementalQueryReturnsOnlyNewerGenerations(): Unit = runBlocking {
        val first = insertImage("kc_gen1_${System.nanoTime()}.jpg", 10)
        val generation = MediaStoreSource(resolver).query(null).first {
            it.id == first.lastPathSegment!!.toLong()
        }.generation
        val second = insertImage("kc_gen2_${System.nanoTime()}.jpg", 20)
        val newer = MediaStoreSource(resolver).query(generation).map { it.id }
        assertTrue(second.lastPathSegment!!.toLong() in newer)
        assertTrue(first.lastPathSegment!!.toLong() !in newer)
    }

    /** ADR 0016 against Android's own MediaStore: a refresh from a checkpoint ends at what one full query shows. */
    @Test
    fun aRefreshOfTheChangesMatchesTheFullQuery(): Unit = runBlocking {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val catalog = MediaStoreCatalog(context)
        assertTrue(volume in catalog.volumes())
        val reader = MediaReader(catalog, pageSize = 2)
        val scope = AccessScope("test", AccessScope.Media.ALL)

        suspend fun truth() = MediaStoreSource(resolver).query(null).filter {
            it.volume == volume
        }.associateBy { it.id }

        val stays = insertImage("kc_stays_${System.nanoTime()}.jpg", 11)
        val goes = insertImage("kc_goes_${System.nanoTime()}.jpg", 12)
        val turns = insertImage("kc_turns_${System.nanoTime()}.jpg", 13)
        val first = reader.read(volume, null, scope, emptyList(), MediaChanges.Ignored) as MediaReading.Read
        assertEquals(truth(), first.rows.associateBy { it.id })

        val state = SourceState(SourceId.media(volume), "test", first.mark.version, first.mark.generation, 1)
        val new = insertImage("kc_new_${System.nanoTime()}.jpg", 14)
        resolver.update(turns, ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, null, null)
        resolver.delete(goes, null, null)
        created -= goes

        val upserts = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val changes = object : MediaChanges {
            override suspend fun add(delta: SourceDelta, new: Int) {
                delta.upserts.mapTo(upserts) { it.key }
                removed += delta.removed
            }

            override suspend fun startOver() {
                upserts.clear()
                removed.clear()
            }
        }
        val second = reader.read(volume, state, scope, first.rows, changes) as MediaReading.Read
        assertEquals(truth(), second.rows.associateBy { it.id })
        // Other apps may add rows of their own meanwhile; ours must be read as changes, not by reading everything.
        assertEquals("only the changes were read", null, second.full)
        assertTrue(goes.lastPathSegment!! in removed)
        assertTrue(new.lastPathSegment!! in upserts && turns.lastPathSegment!! in upserts)
        assertTrue(stays.lastPathSegment!! !in upserts)
    }
}
