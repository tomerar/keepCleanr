// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.gallery

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.safety.CanonicalPath
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.Rules
import io.github.tomerar.keepclear.engine.gallery.ContentKind
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.Source

/** Why a still image is outside the gallery's work entirely (GAL-1, E-G03). These are never read. */
enum class GalleryExclusion { PROTECTED, KEPT, TRASHED, EXCLUDED_LOCATION, JUNK }

/**
 * The live exclusions, rebuilt by the caller from the existing sources: [protectedPaths] from
 * `BackupRoots.protectedPaths` (PROTECTED rules, KeepClear's trash, backup targets), [keptRoots] from `UserChoices`
 * and [excludedRoots] from `BackupRoots.scanExclusions` (backup drives and folders).
 */
class GalleryExclusions(
    val protectedPaths: ProtectedPaths,
    keptRoots: Collection<String> = emptyList(),
    excludedRoots: Collection<String> = emptyList(),
) {
    private val kept = keptRoots.mapNotNull { CanonicalPath.of(it) }
    private val excluded = excludedRoots.mapNotNull { CanonicalPath.of(it) }

    fun isKept(path: String): Boolean = under(path, kept)

    fun isExcluded(path: String): Boolean = under(path, excluded)

    private fun under(path: String, roots: List<String>): Boolean {
        if (roots.isEmpty()) return false
        val canonical = CanonicalPath.of(path) ?: return true
        return roots.any { canonical == it || canonical.startsWith("$it/") }
    }
}

/**
 * The latest completed scan's classified items (`ClassificationSummary`), its ID and whether it was complete.
 * [exclusions] is called again before every read, so a file kept mid-run is never read (E-G09).
 */
class GallerySnapshot(
    val scanId: String,
    val items: List<ClassifiedItem>,
    val scanComplete: Boolean,
    val exclusions: () -> GalleryExclusions,
) {
    companion object {
        fun of(
            scanId: String,
            summary: ClassificationSummary,
            scanComplete: Boolean,
            exclusions: () -> GalleryExclusions,
        ) =
            GallerySnapshot(scanId, summary.groups.flatMap { it.items }, scanComplete, exclusions)
    }
}

/**
 * Whether a run would compare [item] now under [exclusions] (the same decision as before every read). The app uses it
 * to drop shown members that became favourites, kept, protected, trashed, excluded or junk since (C235).
 */
fun galleryCompares(item: ClassifiedItem, exclusions: GalleryExclusions): Boolean =
    GalleryEligibility.decide(item, exclusions) is GalleryEligibility.Decision.Eligible

/** Metadata-only eligibility. It reuses the scan's classification; it is not another scanner. */
internal object GalleryEligibility {
    sealed interface Decision {
        data object NotStill : Decision

        data class Excluded(val reason: GalleryExclusion) : Decision

        /** Still image KeepClear can't read safely yet: a walked file MediaStore doesn't know. */
        data object NoReader : Decision

        data class Eligible(val kind: ContentKind) : Decision
    }

    /**
     * The MediaStore row a photo is read through: the item's own, or the one of a file found by walking folders
     * (S10b), so both are read by the same bounded reader. Null when there is none.
     */
    fun readingRef(scan: ScanItem): KPath.Media? = when (scan.source) {
        Source.MEDIA_STORE -> scan.ref as? KPath.Media
        Source.FILE_WALK -> scan.mediaRef.takeIf { scan.ref is KPath.Local }
    }

    fun decide(item: ClassifiedItem, exclusions: GalleryExclusions): Decision {
        val scan = item.item
        // Only MediaStore says what a file is. One it doesn't know is counted by its name, so it isn't forgotten.
        val still = scan.mime?.startsWith("image/")
            ?: (scan.source == Source.FILE_WALK && FileType.of(scan.path) == FileType.PHOTOS)
        if (!still) return Decision.NotStill
        return when {
            item.ruleId == Rules.USER_KEPT || scan.isFavorite || exclusions.isKept(scan.path) -> {
                Decision.Excluded(GalleryExclusion.KEPT)
            }

            item.category == Category.PROTECTED || exclusions.protectedPaths.isProtected(scan.path) -> {
                Decision.Excluded(GalleryExclusion.PROTECTED)
            }

            scan.isTrashed -> {
                Decision.Excluded(GalleryExclusion.TRASHED)
            }

            exclusions.isExcluded(scan.path) -> {
                Decision.Excluded(GalleryExclusion.EXCLUDED_LOCATION)
            }

            item.category == Category.SAFE -> {
                Decision.Excluded(GalleryExclusion.JUNK)
            }

            readingRef(scan) == null -> {
                Decision.NoReader
            }

            // Screenshots: near-identical text images must not be matched on perceptual hashes alone (E-G05).
            else -> {
                Decision.Eligible(
                    if (item.ruleId ==
                        "screenshots"
                    ) {
                        ContentKind.TEXT_SENSITIVE
                    } else {
                        ContentKind.PHOTO
                    },
                )
            }
        }
    }
}
