// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.enrich

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.ActionPlan
import io.github.tomerar.keepclear.core.safety.OpKind
import io.github.tomerar.keepclear.core.safety.PermanentKinds
import io.github.tomerar.keepclear.core.safety.PermanentReason
import io.github.tomerar.keepclear.core.safety.PlannedOp
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem

/**
 * Builds the unconfirmed "Clean now" / review plan (SAFE-1, REV-3). SAFETY-6: it carries what was scanned and
 * classified, not what is there now; the executor re-checks against it. H2: every op whose safety rests on
 * another copy carries its duplicate group and witnesses, and any op that deletes a witness joins the same group,
 * so the guard rejects a plan that would remove every copy (SAFETY-8).
 */
object CleanPlanner {
    /** Rules that offer a file only because of another one: the photo a messenger copied, the files of an archive. */
    val RELY_ON_ANOTHER_FILE = setOf("wa_sent_copy", "zip_extracted")

    /**
     * SAFETY-8: what of [items] was offered because of another file that [evidence] doesn't name. A scan that ended
     * while the user was confirming may have found that other file gone; planned as they are, these would go without
     * anyone looking for it. [copies]: all of them were chosen among exact copies (S10c), so each needs a proof.
     */
    fun withoutProof(
        items: List<ClassifiedItem>,
        evidence: Map<String, Evidence>,
        copies: Boolean = false,
    ): List<ClassifiedItem> =
        items.filter { it.item.path !in evidence && (copies || it.ruleId in RELY_ON_ANOTHER_FILE) }

    fun plan(id: String, items: List<ClassifiedItem>, evidence: Map<String, Evidence>, reason: String): ActionPlan {
        val groupOfWitness = HashMap<String, String>()
        for (item in items) {
            val ev = evidence[item.item.path] ?: continue
            ev.witnesses.forEach { groupOfWitness[it.path] = ev.group }
        }
        val copies = copies(evidence)
        val sizes = HashMap<String, Int>()
        val ops = items.map { c ->
            val ev = evidence[c.item.path]
            val group = ev?.group ?: groupOfWitness[c.item.path]
            if (group != null) sizes[group] = copies[group]?.size ?: 1
            PlannedOp(
                c.item.ref,
                c.item.path,
                OpKind.TRASH,
                false,
                c.item.size,
                c.item.mtimeMillis,
                c.item.identity,
                expectedSha256 = ev?.sha256,
                duplicateGroup = group,
                ruleId = c.ruleId,
                witnesses = ev?.witnesses.orEmpty(),
                // Owner decision 2026-11-02: only SAFE items can be deleted for good (the executor decides which).
                classifiedSafe = c.category == Category.SAFE,
            )
        }
        return ActionPlan(id, ops, reason, duplicateGroupSizes = sizes)
    }

    /**
     * Copies known per group: every redundant item plus every witness (two Sent copies of one camera photo are a
     * group of three). At least one path of each group always stays.
     */
    fun copies(evidence: Map<String, Evidence>): Map<String, Set<String>> {
        val copies = HashMap<String, MutableSet<String>>()
        for ((path, ev) in evidence) {
            copies.getOrPut(ev.group) { mutableSetOf() }.apply {
                add(path)
                ev.witnesses.forEach { add(it.path) }
            }
        }
        return copies
    }

    /**
     * Owner decision 2026-11-02: which of [items] the executor will delete for good (path → reason), for the
     * confirmation. The same rule the executor applies ([PermanentKinds]) on the same ops, so the sheet says what
     * will happen; the executor decides again per item when it acts.
     */
    fun permanentReasons(
        items: List<ClassifiedItem>,
        now: Long,
        evidence: Map<String, Evidence> = emptyMap(),
    ): Map<String, PermanentReason> = plan("preview", items, evidence, "preview").ops
        .mapNotNull { op -> PermanentKinds.reasonFor(op, now)?.let { op.displayPath to it } }
        .toMap()
}
