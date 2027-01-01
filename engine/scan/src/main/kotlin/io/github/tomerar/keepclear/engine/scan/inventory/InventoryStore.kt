// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.scan.inventory

/** One refresh being prepared. [base] is the published revision everything in it was compared with. */
data class InventoryRun(val id: Long, val base: Long)

/** What became of a run. */
sealed interface Publication {
    data class Published(val revision: Long) : Publication

    /** Someone else published, or started over, after this run started; nothing of this run was written. */
    data object Superseded : Publication
}

/**
 * Where the inventory lives (port; `core:database` implements it, ADR 0016). Nothing staged is visible before
 * [publish], which writes rows, checkpoints, the ledger and the next revision in one transaction, or nothing.
 */
interface InventoryStore {
    /**
     * Starts a run on the current revision, dropping everything any earlier run has staged. If one of those is still
     * working, it can't publish any more: what it staged is no longer whole.
     */
    suspend fun begin(): InventoryRun

    suspend fun states(): List<SourceState>

    /** Every published row of [source], by key. */
    suspend fun rows(source: SourceId): Map<String, InventoryRow>

    /** The published rows of [source] among [keys]. */
    suspend fun rows(source: SourceId, keys: List<String>): Map<String, InventoryRow>

    /** Up to [limit] published keys of [source] after [after], in ascending key order. */
    suspend fun keys(source: SourceId, after: String?, limit: Int): List<String>

    suspend fun ledger(): Map<String, ReviewEntry>

    suspend fun stage(run: InventoryRun, source: SourceId, delta: SourceDelta)

    /** [states] is every source there is from now on: one that isn't in it is forgotten, with its rows. */
    suspend fun publish(run: InventoryRun, states: List<SourceState>, ledger: LedgerDelta): Publication

    suspend fun discard(run: InventoryRun)
}
