// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.util.Random

/**
 * Maintenance S12a: the same facts give the same list, every file counts once, what the user decided stays decided, and
 * what isn't known isn't said.
 */
class SuggestionsTest {
    private val gb = SpaceGoal.GB
    private val mb = 1_000_000L
    private val root = "/storage/emulated/0"
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun file(rel: String, size: Long, identity: String? = null, root: String = this.root) =
        "$root/$rel".let { ScanItem(KPath.Local(it), it, size, now - 400 * day, identity = identity) }

    private fun summary(vararg items: ScanItem) =
        ClassificationSummary.of(items.map { Classifier().classify(it, now = now) })

    private fun entry(item: ScanItem, arrival: Arrival = Arrival.NEW) =
        ReviewEntry(item.path, "test", ContentVersion.of(item), arrival, now - 9 * day, now - 9 * day)

    private fun decision(item: ScanItem, kind: ReviewDecision.Kind, dueAt: Long? = null) =
        ReviewDecision(item.path, ContentVersion.of(item), kind, now - 3 * day, dueAt)

    private fun suggestions(
        summary: ClassificationSummary,
        ledger: List<ReviewEntry> = emptyList(),
        decisions: List<ReviewDecision> = emptyList(),
        copies: List<Set<String>> = emptyList(),
        trash: Total = Total(),
        gap: Long? = null,
        change: KindChange = KindChange.TooEarly,
    ): Suggestions {
        val decided = decisions.associateBy { it.path }
        val downloads = DownloadsReview.of(summary, ledger.associateBy { it.path }, decided, now)
        return Suggestions.of(summary, Suggestions.Facts(downloads, decided, copies, trash, gap, change), now)
    }

    private fun Suggestions.kinds() = list.map { it.kind }

    private fun Suggestions.one(kind: SuggestionKind) = list.single { it.kind == kind }

    private val thumbnail = file("DCIM/.thumbnails/1.jpg", 2 * gb)
    private val app = file("Download/app.apk", 3 * gb)
    private val archive = file("Download/old.zip", 6 * gb)
    private val screenshot = file("Pictures/Screenshots/1.png", 1 * gb)
    private val film = file("DCIM/Camera/film.jpg", 50 * gb)
    private val all = arrayOf(thumbnail, app, archive, screenshot, film)

    @Test
    fun `the order is fixed, and each file is behind one suggestion`() {
        val due = decision(app, ReviewDecision.Kind.LATER, dueAt = now - day)
        val s =
            suggestions(
                summary(*all),
                listOf(entry(app), entry(archive)),
                listOf(due),
                gap = 30 * gb,
                trash = Total(2, gb),
            )
        s.list.map { Triple(it.kind, it.files, it.upTo) } shouldBe listOf(
            Triple(SuggestionKind.DUE, Total(1, 3 * gb), 3 * gb),
            Triple(SuggestionKind.DOWNLOADS, Total(1, 6 * gb), 6 * gb),
            Triple(SuggestionKind.CLEAN, Total(1, 2 * gb), 2 * gb),
            Triple(SuggestionKind.TRASH, Total(2, gb), gb),
            Triple(SuggestionKind.GROUP, Total(1, gb), gb),
            // To back up: never counted as space.
            Triple(SuggestionKind.BACK_UP, Total(1, 50 * gb), null),
        )
        s.goal shouldBe GoalCover(gap = 30 * gb, covered = 13 * gb)
        s.goal!!.missing shouldBe 17 * gb
    }

    @Test
    fun `a gap of 20 GB with 6 GB to review says that 14 are still missing`() {
        val s = suggestions(summary(archive), gap = 20 * gb)
        s.kinds() shouldBe listOf(SuggestionKind.OLDER_DOWNLOADS)
        s.goal shouldBe GoalCover(20 * gb, 6 * gb)
        s.goal!!.missing shouldBe 14 * gb
    }

    @Test
    fun `groups are named only until the gap is covered, and without a goal only the three largest`() {
        val folders =
            listOf(
                "Pictures/Screenshots/1.png",
                "Movies/Telegram/1.mp4",
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/1.mp4",
            )
        val items = folders.mapIndexed { i, f -> file(f, (i + 1) * gb) }
        val s = summary(*items.toTypedArray())
        val groups = suggestions(s, gap = 100 * gb).list.filter { it.kind == SuggestionKind.GROUP }
        groups.map { it.files.bytes } shouldBe groups.map { it.files.bytes }.sortedDescending()
        suggestions(s, gap = groups.first().files.bytes).list.count { it.kind == SuggestionKind.GROUP } shouldBe 1
        (suggestions(s).list.count { it.kind == SuggestionKind.GROUP } <= Suggestions.MOST_GROUPS) shouldBe true
    }

    @Test
    fun `with the goal reached only what waits for a decision stays`() {
        val due = decision(app, ReviewDecision.Kind.LATER, dueAt = now - day)
        val s =
            suggestions(summary(*all), listOf(entry(app), entry(archive)), listOf(due), gap = 0, trash = Total(2, gb))
        s.kinds() shouldBe listOf(SuggestionKind.DUE, SuggestionKind.DOWNLOADS)
        s.goal shouldBe null
        suggestions(summary(*all), gap = 0).quiet shouldBe true
    }

    @Test
    fun `what the user kept or put off is not suggested again until it changes or its day comes`() {
        val kept = decision(screenshot, ReviewDecision.Kind.KEEP)
        val later = decision(archive, ReviewDecision.Kind.LATER, dueAt = now + 3 * day)
        val s = suggestions(summary(screenshot, archive), listOf(entry(archive)), listOf(kept, later), gap = 20 * gb)
        s.quiet shouldBe true
        s.goal shouldBe GoalCover(20 * gb, 0)
        // Another version of the same file was never decided about.
        val changed = screenshot.copy(size = 2 * gb)
        suggestions(summary(changed), decisions = listOf(kept), gap = 20 * gb).kinds() shouldBe
            listOf(SuggestionKind.GROUP)
    }

    @Test
    fun `a group says what of it is elsewhere`() {
        val mine = file("Pictures/Screenshots/1.png", gb)
        val kept = file("Pictures/Screenshots/2.png", 2 * gb)
        val s = suggestions(summary(mine, kept), decisions = listOf(decision(kept, ReviewDecision.Kind.KEEP)))
        s.one(SuggestionKind.GROUP).files shouldBe Total(1, gb)
        s.one(SuggestionKind.GROUP).elsewhere shouldBe Total(1, 2 * gb)
    }

    @Test
    fun `of copies with the same content one always stays, so it isn't counted`() {
        val paths = listOf("a.zip", "b.zip", "c.zip").map { "$root/Download/$it" }
        val items = paths.map { file(it.removePrefix("$root/"), 2 * gb) } + file("Download/x.apk", gb)
        val s = summary(*items.toTypedArray())
        suggestions(s, gap = 20 * gb).goal!!.missing shouldBe 13 * gb
        suggestions(s, gap = 20 * gb, copies = listOf(paths.toSet())).goal!!.missing shouldBe 15 * gb
        // One copy is somewhere else (backed up, or on a card): all of these could go.
        suggestions(s, gap = 20 * gb, copies = listOf(paths.toSet() + "/storage/x/d.zip")).goal!!.missing shouldBe
            13 * gb
    }

    @Test
    fun `one file under two names counts once, and a memory card doesn't count for the phone`() {
        val s = summary(
            file("Download/a.zip", 6 * gb, identity = "7"),
            file("Download/b.zip", 6 * gb, identity = "7"),
            file("Download/card.zip", 9 * gb, root = "/storage/1234-5678"),
        )
        val found = suggestions(s, gap = 20 * gb)
        found.one(SuggestionKind.OLDER_DOWNLOADS).files shouldBe Total(1, 6 * gb)
        found.goal!!.missing shouldBe 14 * gb
    }

    @Test
    fun `downloads that look taken twice are a hint without a size`() {
        val s = summary(
            file("Download/report.pdf", 9 * mb),
            file("Download/Report (1).PDF", 9 * mb),
            file("Download/report (2).pdf", 8 * mb), // another size: another file
            file("Download/holiday (2).pdf", 9 * mb), // another name
        )
        val hint = suggestions(s, gap = 20 * gb)
        hint.kinds() shouldBe listOf(SuggestionKind.REPEATED)
        hint.one(SuggestionKind.REPEATED).files.files shouldBe 2
        hint.one(SuggestionKind.REPEATED).upTo shouldBe null
        hint.goal!!.covered shouldBe 0
    }

    @Test
    fun `a repeated download that was kept or put off isn't asked about again, until it is due or changed`() {
        val one = file("Download/report.pdf", 9 * mb)
        val two = file("Download/report (1).pdf", 9 * mb)
        val changed = decision(two.copy(size = 7 * mb), ReviewDecision.Kind.KEEP)
        val later = ReviewDecision.Kind.LATER
        listOf(
            listOf(decision(one, ReviewDecision.Kind.KEEP), decision(two, ReviewDecision.Kind.KEEP)) to false,
            listOf(decision(one, later, now + day), decision(two, later, now + day)) to false,
            listOf(decision(one, ReviewDecision.Kind.KEEP)) to false,
            listOf(decision(one, later, now - day), decision(two, later, now - day)) to true,
            listOf(changed) to true,
        ).forEach { (decisions, asked) ->
            val kinds = suggestions(summary(one, two), decisions = decisions, gap = 20 * gb).kinds()
            (SuggestionKind.REPEATED in kinds) shouldBe asked
        }
    }

    @Test
    fun `the name of a repeated download loses only the browser's number`() {
        mapOf(
            "a/report (1).pdf" to "report.pdf",
            "a/report(12).pdf" to "report.pdf",
            "a/Report.PDF" to "report.pdf",
            "a/report (2026).pdf" to "report (2026).pdf",
            "a/(1).pdf" to "(1).pdf",
            "a/קבלה (3).pdf" to "קבלה.pdf",
            "a/readme (1)" to "readme",
            "a/.hidden" to ".hidden",
        ).forEach { (path, key) -> "$path=${RepeatedDownloads.key(path)}" shouldBe "$path=$key" }
    }

    @Test
    fun `growth is a reason to back up only when it is known and large`() {
        fun grew(change: KindChange) = suggestions(summary(film), change = change).one(SuggestionKind.BACK_UP).grewBy
        grew(KindChange.TooEarly) shouldBe null
        grew(KindChange.OtherAccess) shouldBe null
        grew(
            KindChange.Between(1, 9, listOf(FileType.PHOTOS to gb, FileType.VIDEOS to 2 * gb, FileType.AUDIO to gb)),
        ) shouldBe
            3 * gb
        grew(KindChange.Between(1, 9, listOf(FileType.PHOTOS to gb, FileType.VIDEOS to -2 * gb))) shouldBe null
    }

    @Test
    fun `the largest files are named, the largest first`() {
        val sizes = listOf(60L, 900, 70, 300, 80)
        val s = suggestions(
            summary(
                *sizes.mapIndexed {
                    i,
                    m,
                    ->
                    file("Pictures/Screenshots/$i.png", m * mb)
                }.toTypedArray(),
            ),
        )
        s.one(SuggestionKind.GROUP).largest.map { it.item.size / mb } shouldBe listOf(900L, 300L, 80L)
    }

    @Test
    fun `little things are left alone`() {
        val s =
            summary(
                file("Pictures/Screenshots/1.png", 9 * mb),
                file("DCIM/Camera/1.jpg", 9 * mb),
                file(
                    "Download/a.pdf",
                    9 * mb,
                ),
            )
        suggestions(s).quiet shouldBe true
        suggestions(ClassificationSummary.of(emptyList()), gap = gb).goal shouldBe GoalCover(gb, 0)
    }

    @Test
    fun `for any phone the list is the same each time, and never promises more than there is`() {
        val random = Random(12)
        val folders =
            listOf("Download", "Pictures/Screenshots", "DCIM/Camera", "DCIM/.thumbnails", "Movies/Telegram", "Music")
        val endings = listOf("zip", "jpg", "mp4", "apk")
        repeat(300) {
            val items = List(random.nextInt(12)) { i ->
                // Every fifth file is another name of one of three files, with that file's size.
                val link = if (random.nextInt(5) == 0) random.nextInt(3) else null
                val folder = folders[random.nextInt(folders.size)]
                val size = link?.let { (it + 1) * 700 * mb } ?: ((1 + random.nextInt(3_000)) * mb)
                file("$folder/f$i.${endings[random.nextInt(endings.size)]}", size, link?.toString())
            }
            val s = summary(*items.toTypedArray())
            val arrivals = Arrival.entries
            val ledger = items.filter { random.nextBoolean() }
                .map { entry(it, arrivals[random.nextInt(arrivals.size)]) }
            val decisions = items.filter { random.nextInt(4) == 0 }.map {
                if (random.nextBoolean()) {
                    decision(it, ReviewDecision.Kind.LATER, now + (random.nextInt(5) - 2) * day)
                } else {
                    decision(it, ReviewDecision.Kind.KEEP)
                }
            }
            val gap = random.nextInt(20) * gb
            val found = suggestions(s, ledger, decisions, gap = gap)
            found shouldBe suggestions(s, ledger, decisions, gap = gap)
            val real = items.distinctBy { it.identity ?: it.path }
            val counted = found.list.filter { it.upTo != null }
            counted.sumOf { it.upTo!! } shouldBeLessThanOrEqual real.sumOf { it.size }
            counted.sumOf { it.files.files }.toLong() shouldBeLessThanOrEqual real.size.toLong()
            found.goal?.covered?.let { it shouldBe counted.sumOf { c -> c.upTo!! } }
            found.list.map { it.kind } shouldBe found.list.map { it.kind }.sorted()
        }
    }
}
