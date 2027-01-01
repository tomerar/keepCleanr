// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision.Kind
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** Maintenance S8b: groups are a way to look at files. What is in one, what never is, and what is kept on the phone. */
class FileGroupsTest {
    private val phone = "/storage/emulated/0"
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun file(path: String, size: Long = 1_000, mtime: Long = now - day, trashed: Boolean = false) =
        (if (path.startsWith("/")) path else "$phone/$path").let {
            ScanItem(KPath.Local(it), it, size, mtime, isTrashed = trashed)
        }

    private fun summary(vararg items: ScanItem): ClassificationSummary {
        val classifier = Classifier()
        return ClassificationSummary.of(items.map { classifier.classify(it, now = now) })
    }

    private fun rule(id: String = "r", vararg types: FileType, edit: GroupRule.() -> GroupRule = { this }) =
        GroupRule(id, "Group $id", types = types.toSet()).edit()

    private fun names(items: List<ClassifiedItem>) = items.map { it.item.path.substringAfterLast('/') }

    private fun groups(rules: List<GroupRule>, summary: ClassificationSummary, vararg decisions: ReviewDecision) =
        FileGroups.of(rules, summary, decisions.associateBy { it.path }, now)

    @Test
    fun `each condition by itself, and all of them together`() {
        val s = summary(
            file("Download/Invoice 1.pdf", 5_000, now - 40 * day),
            file("Download/new invoice.PDF", 9_000, now - day),
            file("Download/song.mp3", 3_000, now - 40 * day),
            file("DCIM/Camera/IMG_1.jpg", 7_000, now - 40 * day),
            file("DCIM/Screenshots/Screenshot_1.png", 100, now - 400 * day),
        )

        fun of(edit: GroupRule.() -> GroupRule) = names(groups(listOf(rule(edit = edit)), s).single().items).toSet()
        of { copy(types = setOf(FileType.DOCUMENTS)) } shouldBe setOf("Invoice 1.pdf", "new invoice.PDF")
        of { copy(place = FilePlace.DOWNLOADS) } shouldBe setOf("Invoice 1.pdf", "new invoice.PDF", "song.mp3")
        of { copy(place = FilePlace.CAMERA) } shouldBe setOf("IMG_1.jpg")
        of { copy(place = FilePlace.SCREENSHOTS) } shouldBe setOf("Screenshot_1.png")
        of { copy(minBytes = 7_000) } shouldBe setOf("new invoice.PDF", "IMG_1.jpg")
        of { copy(olderThanDays = 41) } shouldBe setOf("Screenshot_1.png")
        of { copy(olderThanDays = 40) } shouldBe setOf("Invoice 1.pdf", "song.mp3", "IMG_1.jpg", "Screenshot_1.png")
        of { copy(nameHas = " INVOICE ") } shouldBe setOf("Invoice 1.pdf", "new invoice.PDF")
        of {
            copy(
                types = setOf(FileType.DOCUMENTS),
                place = FilePlace.DOWNLOADS,
                olderThanDays = 30,
                nameHas = "invoice",
            )
        } shouldBe setOf("Invoice 1.pdf")
    }

    @Test
    fun `a name is matched in the file's own name, not in its folder`() {
        val s = summary(file("Download/taxes/photo.jpg"), file("Download/taxes 2026.pdf"))
        names(groups(listOf(rule { copy(nameHas = "taxes") }), s).single().items) shouldBe listOf("taxes 2026.pdf")
    }

    @Test
    fun `a file with no date is never old`() {
        val s = summary(file("Download/a.pdf", mtime = 0))
        groups(listOf(rule { copy(olderThanDays = 1) }), s).single().items.shouldBeEmpty()
    }

    @Test
    fun `places are folders of the phone or a card, not words in a path`() {
        mapOf(
            "$phone/Download/a.pdf" to FilePlace.DOWNLOADS,
            "/storage/1A2B-3C4D/Download/a.pdf" to FilePlace.DOWNLOADS,
            "$phone/DCIM/Camera/a.jpg" to FilePlace.CAMERA,
            "$phone/Pictures/Screenshots/a.png" to FilePlace.SCREENSHOTS,
            "$phone/DCIM/Screenshots/a.png" to FilePlace.SCREENSHOTS,
            "$phone/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/a.jpg" to FilePlace.WHATSAPP,
            "$phone/Pictures/Telegram/a.jpg" to FilePlace.TELEGRAM,
            "$phone/Documents/Download/a.pdf" to null,
            "$phone/Documents/Download" to null,
            "$phone/Documents/whatsapp.pdf" to null,
        ).forEach { (path, place) ->
            path to FilePlace.entries.filter { it != FilePlace.ANYWHERE && it.contains(path) } shouldBe
                (path to listOfNotNull(place))
        }
    }

    @Test
    fun `overlapping groups each show a file and together count it once`() {
        val s = summary(file("Download/a.pdf", 5_000), file("Download/b.zip", 3_000), file("Documents/c.pdf", 2_000))
        val g = groups(
            listOf(rule("docs", FileType.DOCUMENTS), rule("down") { copy(place = FilePlace.DOWNLOADS) }),
            s,
        )
        g.map { it.total } shouldBe listOf(Total(2, 7_000), Total(2, 8_000))
        FileGroups.together(g) shouldBe Total(3, 10_000)
    }

    @Test
    fun `a moved file is where it is now, and its exclusion stays with the old place`() {
        val r = rule("docs", FileType.DOCUMENTS) {
            copy(place = FilePlace.DOWNLOADS, excluded = setOf("$phone/Download/a.pdf"))
        }
        val before = groups(listOf(r), summary(file("Download/a.pdf"), file("Download/b.pdf"))).single()
        names(before.items) shouldBe listOf("b.pdf")
        names(before.excluded) shouldBe listOf("a.pdf")
        val after = groups(listOf(r), summary(file("Documents/a.pdf"), file("Download/b.pdf"))).single()
        names(after.items) shouldBe listOf("b.pdf")
        after.excluded.shouldBeEmpty()
    }

    @Test
    fun `what the scan no longer sees is in no group`() {
        // A revoked permission or a pulled card: the rule stays, nothing of the old files is remembered.
        val r = rule("docs", FileType.DOCUMENTS)
        groups(listOf(r), summary(file("Download/a.pdf"))).single().total shouldBe Total(1, 1_000)
        groups(listOf(r), summary()).single() shouldBe FileGroup(r)
    }

    @Test
    fun `protected files, bins and other apps' own folders are in no group`() {
        val s = summary(
            file("Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14", 9_000_000),
            file("DCIM/.trashed-1800000000-a.jpg", 9_000_000, trashed = true),
            file("Android/data/com.example/files/big.bin", 9_000_000),
            file("Download/a.pdf", 1_000_000),
        )
        names(groups(listOf(rule { copy(minBytes = 1_000_000) }), s).single().items) shouldBe listOf("a.pdf")
        names(FileGroups.preview(rule { copy(minBytes = 1_000_000) }, s, now).items) shouldBe listOf("a.pdf")
    }

    @Test
    fun `a group that is off shows nothing but can still be previewed`() {
        val s = summary(file("Download/a.pdf"))
        val off = rule("docs", FileType.DOCUMENTS) { copy(enabled = false) }
        groups(listOf(off), s) shouldContainExactly listOf(FileGroup(off))
        FileGroups.preview(off, s, now).total shouldBe Total(1, 1_000)
        FileGroups.preview(rule(), s, now).items.shouldBeEmpty()
    }

    @Test
    fun `a reminder is for one version of a file and comes back when its day comes`() {
        val a = file("Download/a.pdf")
        val r = listOf(rule("docs", FileType.DOCUMENTS), rule("down") { copy(place = FilePlace.DOWNLOADS) })

        fun later(at: Long, item: ScanItem = a, decidedAt: Long = now - 1_000, kind: Kind = Kind.LATER) =
            ReviewDecision(item.path, ContentVersion.of(item), kind, decidedAt, at.takeIf { kind == Kind.LATER })

        val waiting = groups(r, summary(a), later(now + day))
        waiting.map { it.later } shouldBe listOf(setOf(a.path), setOf(a.path))
        FileGroups.due(waiting).shouldBeEmpty()
        FileGroups.nextDueAt(waiting, mapOf(a.path to later(now + day))) shouldBe now + day

        val due = groups(r, summary(a), later(now))
        FileGroups.due(due) shouldBe setOf(a.path)
        FileGroups.nextDueAt(due, mapOf(a.path to later(now))) shouldBe null

        // The phone's clock went back to before the decision: better now than years from now.
        FileGroups.due(groups(r, summary(a), later(now + 900 * day, decidedAt = now + 899 * day))) shouldBe
            setOf(a.path)
        // Changed since, or "keep": no reminder. The file itself stays in the group either way.
        for (d in listOf(later(now, file("Download/a.pdf", size = 2)), later(0, kind = Kind.KEEP))) {
            val g = groups(r, summary(a), d)
            FileGroups.due(g).shouldBeEmpty()
            g.first().later.shouldBeEmpty()
            g.first().total shouldBe Total(1, 1_000)
        }
    }

    @Test
    fun `written and read back, with no word about which files matched`() {
        val rules = listOf(
            rule("a", FileType.DOCUMENTS, FileType.PHOTOS) {
                copy(name = "חשבוניות „2026” \"x\"", place = FilePlace.DOWNLOADS, nameHas = "a\\b", olderThanDays = 30)
            },
            rule("b") { copy(enabled = false, minBytes = 5_000_000_000, excluded = setOf("$phone/Download/c.pdf")) },
        )
        val text = GroupRulesFormat.write(rules)
        GroupRulesFormat.read(text) shouldBe GroupRulesFormat.Read.Ok(rules)
        text shouldNotContain "items"
        GroupRulesFormat.read(null) shouldBe GroupRulesFormat.Read.Ok(emptyList())
        GroupRulesFormat.read("") shouldBe GroupRulesFormat.Read.Ok(emptyList())
    }

    @Test
    fun `stored names never change`() {
        FileType.entries.map { it.name } shouldBe
            listOf("PHOTOS", "VIDEOS", "AUDIO", "DOCUMENTS", "ARCHIVES", "INSTALLERS", "OTHER")
        FilePlace.entries.map { it.name } shouldBe
            listOf("ANYWHERE", "DOWNLOADS", "CAMERA", "SCREENSHOTS", "WHATSAPP", "TELEGRAM")
        val v1 = """{"v":1,"groups":[{"id":"a","name":"n","enabled":true,"types":["AUDIO"],"place":"CAMERA",""" +
            """"minBytes":1,"olderThanDays":2,"nameHas":"x","excluded":["/p"]}]}"""
        GroupRulesFormat.read(v1) shouldBe GroupRulesFormat.Read.Ok(
            listOf(GroupRule("a", "n", true, setOf(FileType.AUDIO), FilePlace.CAMERA, 1, 2, "x", setOf("/p"))),
        )
    }

    @Test
    fun `a damaged or newer file is refused whole, never half read`() {
        val good = GroupRulesFormat.write(listOf(rule("a", FileType.AUDIO)))
        listOf(
            "not json",
            "[]",
            "{}",
            good.dropLast(3),
            good.replace("\"v\":1", "\"v\":2"),
            good.replace("AUDIO", "SMELLS"),
            good.replace("\"ANYWHERE\"", "\"MOON\""),
            good.replace("\"minBytes\":0", "\"minBytes\":-5"),
            good.replace("\"olderThanDays\":0", "\"olderThanDays\":\"soon\""),
            good.replace("\"name\":\"Group a\"", "\"name\":\"\""),
            good.replace("\"types\":[\"AUDIO\"]", "\"types\":[]"),
            GroupRulesFormat.write(listOf(rule("a", FileType.AUDIO), rule("a", FileType.VIDEOS))),
            GroupRulesFormat.write(List(GroupRule.MAX_RULES + 1) { rule("$it", FileType.AUDIO) }),
        ).forEach {
            it.take(60) to GroupRulesFormat.read(it) shouldBe (it.take(60) to GroupRulesFormat.Read.Unreadable)
        }
    }
}
