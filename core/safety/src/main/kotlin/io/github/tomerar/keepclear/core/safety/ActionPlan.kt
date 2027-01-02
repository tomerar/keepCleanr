// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.safety

import io.github.tomerar.keepclear.core.storage.KPath

/** Stored by name; never rename (MIG-2). */
enum class OpKind {
    /** Move a user file/folder into the 30-day trash. */
    TRASH,

    /** Permanently delete something already in the trash (purge / Empty now). */
    PURGE,

    /** Put a trashed item back. */
    RESTORE,

    /**
     * Free a MOVE original after L3 verification (requires [PlannedOp.expectedSha256]). Owner decision P1
     * (2026-11-03): the executor deletes it for good ([PermanentReason.VERIFIED_BACKUP]) when its
     * [PlannedOp.backupProof] holds; with the user's "keep the original in the trash too" setting it goes to the
     * 30-day trash instead.
     */
    MOVE_DELETE_ORIGINAL,

    /**
     * Put back a trashed item that changed since it was trashed, only into a separate folder
     * (`KeepClear/Restored-changed/`) after an explicit confirmation; never over anything (owner decision 1.2).
     */
    RESTORE_CHANGED,

    /**
     * Owner decision 2026-11-02: delete one file for good, now, without the 30-day trash. Never in a plan the caller
     * builds ([SafetyGuard] rejects it): only the [ActionExecutor] turns a [TRASH] op into this, when
     * [PermanentKinds.reasonFor] says the item rebuilds itself or is already in another app's bin.
     */
    DELETE_FOR_GOOD,
}

/**
 * One operation as the user saw it in the confirmation. [displayPath] is the absolute path shown and
 * used for PROTECTED matching (required even for SAF/MediaStore refs, which have opaque ids).
 */
data class PlannedOp(
    val ref: KPath,
    val displayPath: String,
    val kind: OpKind,
    val isDirectory: Boolean,
    val expectedSize: Long,
    val expectedMtime: Long,
    val expectedIdentity: String? = null,
    /** What the file held when it was compared (a duplicate) or backed up; it is read again right before it goes. */
    val expectedSha256: String? = null,
    /** Duplicate group id when this op deletes one copy of a duplicate (SAFETY-8). */
    val duplicateGroup: String? = null,
    /** Classification rule, recorded in the trash entry for "why was this deleted". */
    val ruleId: String? = null,
    /** Verified backup copy for MOVE originals (TRASH-5). */
    val verifiedCopy: String? = null,
    /**
     * The copies that make this op safe (H2): the other copy of a duplicate, or every extracted file of an
     * archive. The executor re-stats each right before acting and skips the op if any is gone or changed.
     */
    val witnesses: List<Witness> = emptyList(),
    /**
     * The user confirmed "this is the last copy" for this item (owner decision 1.3): another trashed item was
     * deleted because this one existed, so deleting it too leaves no copy outside the trash.
     */
    val lastCopyConfirmed: Boolean = false,
    /**
     * What the user saw for this item in the confirmation, when it differs from [displayPath] (e.g. a trashed
     * item is shown by its original path). The guard matches the [Confirmation] against this.
     */
    val shownAs: String? = null,
    /**
     * The classification put this item in SAFE (not moved to REVIEW by a keep signal). Only SAFE items can be deleted
     * for good ([PermanentKinds]); REVIEW deletions always go to the trash.
     */
    val classifiedSafe: Boolean = false,
    /** Set only by the [ActionExecutor] on the op it hands over as [OpKind.DELETE_FOR_GOOD]; null in every plan. */
    val permanentReason: PermanentReason? = null,
    /** Owner decision P1: the copy's check at free time, for [OpKind.MOVE_DELETE_ORIGINAL] only ([SafetyGuard]). */
    val backupProof: BackupProof? = null,
    /**
     * G4b (GAL-8, C227): the keep-one evidence of **every** similar-photos group this photo belongs to (overlapping
     * groups each keep a member); empty for every other op. It is never a [Witness] and never makes the op permanent
     * ([VisualRetention]).
     */
    val visualGroups: List<VisualRetention> = emptyList(),
) {
    /** The path the confirmation must contain for this op (review PR B). */
    val confirmKey: String get() = shownAs ?: displayPath
}

/**
 * The user's tap on a confirm button (review PR B): created by the confirm UI at the moment of the tap, from
 * exactly the items it showed, never by a ViewModel. A plan confirmed with it may only contain ops whose
 * [PlannedOp.confirmKey] is in [paths].
 */
class Confirmation private constructor(val at: Long, val paths: Set<String>) {
    companion object {
        fun of(shownPaths: Collection<String>, at: Long): Confirmation = Confirmation(at, shownPaths.toSet())
    }
}

/**
 * A file that must still be there, unchanged, for an op to proceed (H2, SAFETY-8). The executor compares the size,
 * the modification time when [mtime] is known, and the SHA-256 when [sha256] was recorded (D6).
 */
data class Witness(
    val ref: KPath,
    val path: String,
    val size: Long,
    /** Modification time when the witness was found; null = not recorded (only the size is compared). */
    val mtime: Long? = null,
    /** SHA-256 the witness had when it was found (duplicates); null = not recorded. */
    val sha256: String? = null,
)

/**
 * What the user confirmed (design.md §3.3). The confirmation UI renders from the plan; [confirm]
 * stamps it. A plan is only valid in the process [sessionId] it was confirmed in (SAFETY-1, MIG-5).
 */
data class ActionPlan(
    val id: String,
    val ops: List<PlannedOp>,
    val reason: String,
    /** Number of copies that exist on the device for each duplicate group referenced by [ops]. */
    val duplicateGroupSizes: Map<String, Int> = emptyMap(),
    val confirmedAt: Long? = null,
    val sessionId: String? = null,
    /** Paths the user confirmed; null = no [Confirmation] (only the two-argument form, used by engine tests). */
    val confirmedPaths: Set<String>? = null,
) {
    val totalBytes: Long get() = ops.sumOf { it.expectedSize }

    /** Engine/test form: confirms every op as shown. The app must use the [Confirmation] form (Konsist). */
    fun confirm(now: Long, session: String): ActionPlan =
        copy(confirmedAt = now, sessionId = session, confirmedPaths = ops.map { it.confirmKey }.toSet())

    /** The app's form: [confirmation] comes from the user's tap; [session] identifies this process. */
    fun confirm(confirmation: Confirmation, session: String): ActionPlan =
        copy(confirmedAt = confirmation.at, sessionId = session, confirmedPaths = confirmation.paths)
}
