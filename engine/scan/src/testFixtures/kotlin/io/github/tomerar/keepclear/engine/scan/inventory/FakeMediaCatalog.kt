// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

import io.github.tomerar.keepclear.engine.scan.FakeMediaStore
import io.github.tomerar.keepclear.engine.scan.MediaRow

/** [FakeMediaStore] read page by page, with Android's rules and a few ways a provider can break them. */
class FakeMediaCatalog(private val store: FakeMediaStore, private val volumeNames: () -> List<String>) : MediaCatalog {
    enum class Call { VOLUMES, MARK, ROWS, CHANGES, MEMBERS }

    /** Called before every answer: change the store here to make a refresh race, or throw to make it fail. */
    var before: ((Call) -> Unit)? = null

    /** A provider that ignores the bounds of a change query and hands out everything. */
    var ignoresBounds = false

    val calls = mutableListOf<Call>()
    var rowsRead = 0
        private set
    var membersRead = 0
        private set

    fun reset() {
        calls.clear()
        rowsRead = 0
        membersRead = 0
    }

    private fun on(call: Call) {
        before?.invoke(call)
        calls += call
    }

    override suspend fun volumes(): List<String> = on(Call.VOLUMES).let { volumeNames() }

    override suspend fun mark(volume: String): MediaMark {
        on(Call.MARK)
        return store.volume(volume).let { MediaMark(it.version, it.generation) }
    }

    override suspend fun rows(volume: String, afterId: Long, limit: Int): List<MediaRow> {
        on(Call.ROWS)
        return store.volume(volume).rows.values.filter { it.id > afterId }.take(limit).also { rowsRead += it.size }
    }

    override suspend fun changes(volume: String, after: ChangeKey, through: Long, limit: Int): List<MediaRow> {
        on(Call.CHANGES)
        val all = store.volume(volume).rows.values
        if (ignoresBounds) return all.toList().also { rowsRead += it.size }
        return all.filter { ChangeKey(it.generation, it.id) > after && it.generation <= through }
            .sortedWith(compareBy({ it.generation }, { it.id })).take(limit).also { rowsRead += it.size }
    }

    override suspend fun members(volume: String, afterId: Long, limit: Int): List<MediaMember> {
        on(Call.MEMBERS)
        return store.volume(volume).rows.values.filter { it.id > afterId }.take(limit)
            .map { MediaMember(it.id, it.generation) }.also { membersRead += it.size }
    }
}
