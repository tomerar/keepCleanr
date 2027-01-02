// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision.Kind
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Maintenance S5: what waits in Downloads, from what scans saw and what the user decided (U2–U5, T13). */
class DownloadsReviewTest {
    private val download = "/storage/emulated/0/Download"
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun file(name: String, size: Long = 1_000, mtime: Long = now - day, folder: String = download) =
        "$folder/$name".let { ScanItem(KPath.Local(it), it, size, mtime) }

    private fun seen(
        item: ScanItem,
        arrival: Arrival = Arrival.NEW,
        version: ContentVersion = ContentVersion.of(
            item,
        ),
    ) =
        item.path to ReviewEntry(item.path, "walk:/storage/emulated/0", version, arrival, now - day, now - day)

    private fun decided(
        item: ScanItem,
        kind: Kind,
        dueAt: Long? = null,
        version: ContentVersion = ContentVersion.of(
            item,
        ),
    ) =
        item.path to ReviewDecision(item.path, version, kind, now - 1_000, dueAt)

    private fun review(
        items: List<ScanItem>,
        ledger: List<Pair<String, ReviewEntry>> = items.map { seen(it) },
        decisions: List<Pair<String, ReviewDecision>> = emptyList(),
        kept: List<String> = emptyList(),
    ): DownloadsReview {
        val classifier = Classifier(keptByUser = kept)
        val summary = ClassificationSummary.of(items.map { classifier.classify(it, now = now) })
        return DownloadsReview.of(summary, ledger.toMap(), decisions.toMap(), now)
    }

    private fun List<Download>.names() = map { it.path.substringAfterLast('/') }

    private fun DownloadsReview.state(item: ScanItem) = find(item.path)?.state

    @Test
    fun `a name only sorts a file into a list`() {
        mapOf(
            "app.apk" to FileType.INSTALLERS,
            "APP.APKS" to FileType.INSTALLERS,
            "bundle.xapk" to FileType.INSTALLERS,
            "photos.zip" to FileType.ARCHIVES,
            "backup.tar.gz" to FileType.ARCHIVES,
            "חשבונית.pdf" to FileType.DOCUMENTS,
            "table.XLSX" to FileType.DOCUMENTS,
            "invoice.pdf.apk" to FileType.INSTALLERS,
            "invoice.pdf   .apk " to FileType.INSTALLERS,
            "apk" to FileType.OTHER,
            "app.apk.jpg" to FileType.PHOTOS,
            "no-extension" to FileType.OTHER,
            "film.mp4" to FileType.VIDEOS,
            "voice-note.OPUS" to FileType.AUDIO,
            "photo.heic" to FileType.PHOTOS,
            "disk.iso" to FileType.OTHER,
        ).forEach { (name, kind) -> "$name ${FileType.of("$download/v1.zip/$name")}" shouldBe "$name $kind" }
    }

    @Test
    fun `new and changed files wait, and nothing else does`() {
        val apk = file("a.apk", mtime = now - 3 * day)
        val newer = file("b.apk", mtime = now - day)
        val zip = file("c.zip")
        val old = file("old.pdf")
        val unseen = file("just-arrived.pdf")
        val temp = file("x.tmp")
        val r = review(
            listOf(apk, newer, zip, old, unseen, temp),
            listOf(seen(apk), seen(newer, Arrival.CHANGED), seen(zip), seen(old, Arrival.BASELINE), seen(temp)),
        )
        r.waiting.names() shouldContainExactlyInAnyOrder listOf("a.apk", "b.apk", "c.zip")
        r.pending shouldBe Total(3, 3_000)
        r.existing shouldBe Total()
        r.state(apk) shouldBe DownloadState.NEW
        r.state(newer) shouldBe DownloadState.CHANGED
        // What was there before, and what no finished scan has on record yet, is listed but never called new.
        r.state(old) shouldBe DownloadState.BEFORE
        r.state(unseen) shouldBe DownloadState.UNKNOWN
        // A download that isn't finished is no file to decide about.
        r.state(temp) shouldBe null
        // They are the scan's own items: same rule, category and explanation as in the review lane.
        r.waiting.all { it.item.category == Category.REVIEW } shouldBe true
        r.waiting.filter { it.type == FileType.INSTALLERS }.map { it.item.ruleId }.toSet() shouldBe
            setOf("apk_files")
    }

    @Test
    fun `U2 files that were already there are never new, and only large ones are offered, apart`() {
        val big = file("film.mkv", size = DownloadsReview.LARGE_BYTES)
        val small = file("note.txt", size = DownloadsReview.LARGE_BYTES - 1)
        val r = review(listOf(big, small), listOf(seen(big, Arrival.BASELINE), seen(small, Arrival.BASELINE)))
        r.waiting.shouldBeEmpty()
        r.pending shouldBe Total()
        r.existing shouldBe Total(1, DownloadsReview.LARGE_BYTES)
        r.all.filter { it.large }.names() shouldBe listOf("film.mkv")
        review(listOf(big), listOf(seen(big, Arrival.BASELINE)), listOf(decided(big, Kind.KEEP))).run {
            existing shouldBe Total()
            state(big) shouldBe DownloadState.KEPT
        }
        // A decision about another version (the media index was rebuilt since) says nothing about this one.
        val other = decided(big, Kind.KEEP, version = ContentVersion(1, 1))
        review(listOf(big), listOf(seen(big, Arrival.BASELINE)), listOf(other)).existing.files shouldBe 1
    }

    @Test
    fun `T13 a decision holds for one version, and a reminder comes back on its day`() {
        val a = file("a.apk")
        review(listOf(a), decisions = listOf(decided(a, Kind.KEEP))).pending shouldBe Total()
        // Replaced since: the scan saw the new version, the decision was about the old one.
        val replaced = a.copy(size = 2_000)
        review(listOf(replaced), decisions = listOf(decided(a, Kind.KEEP))).pending shouldBe Total(1, 2_000)
        val later = review(listOf(a), decisions = listOf(decided(a, Kind.LATER, now + day)))
        later.pending shouldBe Total()
        later.later shouldBe Total(1, 1_000)
        later.nextDueAt shouldBe now + day
        later.all.single().run { state to dueAt } shouldBe (DownloadState.LATER to now + day)
        review(listOf(a), decisions = listOf(decided(a, Kind.LATER, now))).run {
            pending shouldBe Total(1, 1_000)
            this.later shouldBe Total()
            state(a) shouldBe DownloadState.DUE
        }
    }

    @Test
    fun `a version the ledger doesn't know yet is left to the review lane`() {
        val a = file("a.apk")
        val r = review(listOf(a), listOf(seen(a, version = ContentVersion(5, 5))))
        r.pending shouldBe Total()
        r.newestAt shouldBe null
        // It can still be looked at and chosen; only a decision needs to know the version.
        r.all.single().run { Triple(state, entry, selectable) } shouldBe Triple(DownloadState.UNKNOWN, null, true)
    }

    @Test
    fun `protected, kept and trashed files and other apps' folders never wait here`() {
        val kept = file("mine.zip")
        val inside = file("b.zip", folder = "$download/Keep me")
        val chats = file("msgstore.db.crypt14")
        val trashed = file("gone.zip").copy(isTrashed = true)
        val r = review(listOf(kept, inside, chats, trashed), kept = listOf(kept.path, "$download/Keep me"))
        r.pending shouldBe Total()
        r.existing shouldBe Total()
        r.newestAt shouldBe null
        // They are listed as what they are, and can't be chosen. What is in a trash isn't listed.
        r.all.names() shouldContainExactlyInAnyOrder listOf("mine.zip", "b.zip", "msgstore.db.crypt14")
        r.all.map { it.state to it.selectable }.toSet() shouldBe setOf(DownloadState.NOT_REVIEWED to false)
    }

    @Test
    fun `what was cleaned or decided leaves every number at once`() {
        val items = listOf(file("a.apk"), file("b.zip", size = 7), file("big.mkv", size = 60_000_000))
        val r = review(items, listOf(seen(items[0]), seen(items[1]), seen(items[2], Arrival.BASELINE)))
        r.without(setOf("/other")) shouldBe r
        val rest = r.without(setOf(items[0].path, items[2].path))
        rest.all.names() shouldBe listOf("b.zip")
        rest.pending shouldBe Total(1, 7)
        rest.existing shouldBe Total()
    }

    @Test
    fun `only files nobody decided about and that arrived later are called new`() {
        val fresh = file("a.apk")
        val changed = file("b.pdf")
        val due = file("c.zip")
        review(listOf(fresh)).allNew shouldBe true
        review(listOf(fresh, changed), listOf(seen(fresh), seen(changed, Arrival.CHANGED))).allNew shouldBe false
        // A reminder that came due was seen before: it waits, but it isn't new.
        val reminded = review(listOf(fresh, due), decisions = listOf(decided(due, Kind.LATER, dueAt = now - 1)))
        reminded.state(due) shouldBe DownloadState.DUE
        reminded.pending.files shouldBe 2
        reminded.allNew shouldBe false
        reminded.without(setOf(due.path)).let {
            it.state(due) shouldBe null
            it.allNew shouldBe true
        }
        // A reminder whose day hasn't come is put aside, and nothing waiting isn't "new" either.
        val later = review(listOf(due), decisions = listOf(decided(due, Kind.LATER, dueAt = now + day)))
        later.waiting.shouldBeEmpty()
        later.allNew shouldBe false
    }

    @Test
    fun `only the download folders are listed, and other apps' own folders are not`() {
        val here = file("a.pdf")
        val card = file("b.pdf", folder = "/storage/1A2B-3C4D/Download")
        val elsewhere = file("c.pdf", folder = "/storage/emulated/0/Documents")
        val app = file("d.pdf", folder = "/storage/emulated/0/Android/media/org.example/Download")
        review(listOf(here, card, elsewhere, app)).all.names() shouldContainExactlyInAnyOrder listOf("a.pdf", "b.pdf")
    }
}
