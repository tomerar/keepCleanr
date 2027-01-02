// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

/**
 * The store's contract in memory: staged rows are invisible, publishing is all or nothing and only works on the
 * revision the run started from. [before] can throw at any call, to stop a refresh at every possible moment.
 */
class MemoryInventoryStore : InventoryStore {
    enum class Call { BEGIN, STATES, ROWS, COUNT, KEYS, LEDGER, STAGE, UNSTAGE, PUBLISH, DISCARD }

    private class Stage(val upserts: MutableMap<Pair<SourceId, String>, InventoryRow?> = mutableMapOf())

    var before: ((Call) -> Unit)? = null
    var revision = 0L
        private set
    private var nextRun = 1L
    private val rows = HashMap<SourceId, java.util.TreeMap<String, InventoryRow>>()
    private var states = emptyList<SourceState>()
    private var ledger = emptyMap<String, ReviewEntry>()
    private val stages = HashMap<Long, Stage>()

    /** Runs with something staged that nobody published or dropped. */
    val openRuns: Int get() = stages.size

    /** Rows written by [stage] since the last reset. */
    var written = 0

    /** The published inventory as plain data, to compare before and after. */
    fun published(): Triple<Map<SourceId, Map<String, InventoryRow>>, List<SourceState>, Map<String, ReviewEntry>> =
        Triple(rows.filterValues { it.isNotEmpty() }.mapValues { it.value.toMap() }, states, ledger)

    private fun on(call: Call) = before?.invoke(call)

    override suspend fun begin(): InventoryRun {
        on(Call.BEGIN)
        val run = InventoryRun(nextRun++, revision)
        stages.clear()
        stages[run.id] = Stage()
        return run
    }

    override suspend fun states() = on(Call.STATES).let { states }

    override suspend fun rows(source: SourceId, after: String?, limit: Int): List<InventoryRow> =
        on(Call.ROWS).let { rows[source]?.after(after)?.values?.take(limit).orEmpty() }

    override suspend fun count(source: SourceId) = on(Call.COUNT).let { rows[source]?.size ?: 0 }

    override suspend fun rows(source: SourceId, keys: List<String>): Map<String, InventoryRow> =
        on(Call.ROWS).let { rows[source]?.let { all -> keys.mapNotNull { all[it] }.associateBy { it.key } }.orEmpty() }

    override suspend fun keys(source: SourceId, after: String?, limit: Int): List<String> = on(Call.KEYS).let {
        rows[source]?.after(after)?.keys?.take(limit).orEmpty()
    }

    private fun java.util.TreeMap<String, InventoryRow>.after(key: String?) = if (key ==
        null
    ) {
        this
    } else {
        tailMap(key, false)
    }

    override suspend fun ledger() = on(Call.LEDGER).let { ledger }

    override suspend fun stage(run: InventoryRun, source: SourceId, delta: SourceDelta) {
        on(Call.STAGE)
        val stage = stages[run.id] ?: return // dropped by a later begin(): publishing will say so
        delta.upserts.forEach { stage.upserts[source to it.key] = it }
        delta.removed.forEach { stage.upserts[source to it] = null }
        written += delta.upserts.size + delta.removed.size
    }

    override suspend fun unstage(run: InventoryRun, source: SourceId) {
        on(Call.UNSTAGE)
        stages[run.id]?.upserts?.keys?.removeAll { it.first == source }
    }

    override suspend fun publish(run: InventoryRun, states: List<SourceState>, ledger: LedgerDelta): Publication {
        on(Call.PUBLISH)
        val stage = stages.remove(run.id)
        if (stage == null || run.base != revision) return Publication.Superseded
        for ((at, row) in stage.upserts) {
            val source = rows.getOrPut(at.first) { java.util.TreeMap() }
            if (row == null) source.remove(at.second) else source[at.second] = row
        }
        this.states = states
        rows.keys.retainAll(states.mapTo(HashSet()) { it.source })
        this.ledger = this.ledger + ledger.upserts.associateBy { it.path } - ledger.removed.toSet()
        return Publication.Published(++revision)
    }

    override suspend fun discard(run: InventoryRun) {
        on(Call.DISCARD)
        stages.remove(run.id)
    }
}
