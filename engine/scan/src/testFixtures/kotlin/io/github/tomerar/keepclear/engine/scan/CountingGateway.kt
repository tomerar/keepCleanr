// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat
import io.github.tomerar.keepclear.core.storage.StorageGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import java.io.FilterInputStream
import java.io.InputStream

/**
 * Counts what a refresh really costs (maintenance plan, S1): folders listed, entries enumerated, file bodies opened
 * and bytes read. Wraps any gateway, so the same numbers come from the fake phone and from real files.
 */
class CountingGateway(private val inner: StorageGateway) : StorageGateway by inner {
    var foldersListed = 0
        private set
    var entriesEnumerated = 0
        private set
    var bodiesOpened = 0
        private set
    var bytesRead = 0L
        private set

    fun reset() {
        foldersListed = 0
        entriesEnumerated = 0
        bodiesOpened = 0
        bytesRead = 0
    }

    override fun list(dir: KPath): Flow<Stat> {
        foldersListed++
        return inner.list(dir).onEach { entriesEnumerated++ }
    }

    override suspend fun openRead(path: KPath): InputStream {
        bodiesOpened++
        val body = inner.openRead(path)
        return object : FilterInputStream(body) {
            override fun read(): Int = super.read().also { if (it >= 0) bytesRead++ }

            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, len).also { if (it > 0) bytesRead += it }
        }
    }
}
