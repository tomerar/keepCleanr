// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage.media

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/** Maintenance plan T05: no cursor is a failure, never an empty library. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaStoreSourceFailureTest {
    private class Provider(private val answer: (Array<out String>) -> Cursor?) : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor? = answer(projection!!)

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? =
            answer(p!!)

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private fun query(answer: (Array<out String>) -> Cursor?) = runBlocking {
        ShadowContentResolver.registerProviderInternal("media", Provider(answer))
        MediaStoreSource(ApplicationProvider.getApplicationContext<Application>().contentResolver).query(null)
    }

    @Test
    fun `no cursor is reported as a failure`() {
        assertThrows(MediaUnavailableException::class.java) { query { null } }
    }

    @Test
    fun `an empty cursor is an empty library`() {
        assertEquals(emptyList<Any>(), query { MatrixCursor(it) })
    }
}
