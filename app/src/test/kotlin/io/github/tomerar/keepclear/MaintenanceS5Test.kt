// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.DownloadState
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Maintenance S5 on Home's real ViewModel, in both flavors: what is new in Downloads, and the user's decisions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS5Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val download = "$ROOT/Download"
    private val recent get() = System.currentTimeMillis() - 3_600_000

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
    }

    @After
    fun tearDown() = p.close()

    private val HomeViewModel.ui get() = state.value.downloads!!
    private val HomeViewModel.pending get() = ui.review.waiting.map { it.path }

    /** A phone KeepClear has already looked at once. */
    private fun known(): HomeViewModel {
        p.add("$download/old.pdf")
        p.add("$download/film.mkv", size = 70_000_000)
        p.add("$ROOT/DCIM/Camera/1.jpg", mime = "image/jpeg")
        return p.home().also {
            it.refresh()
            p.awaitShown(it)
        }
    }

    private fun withNewApk(): HomeViewModel {
        val vm = known()
        p.add("$download/app.apk", size = 5_000, mtime = recent)
        p.scan(vm)
        return vm
    }

    private fun await(what: String, condition: () -> Boolean) = TestApp.awaitMain(what, done = condition)

    private fun decisions() = runBlocking { p.app.reviewDecisions.all() }

    @Test
    fun `U1 U2 the first look calls nothing new, and offers only large files, apart`() {
        val before = System.currentTimeMillis()
        val vm = known()
        assertTrue(vm.ui.firstLook)
        assertTrue(vm.ui.upToDate)
        assertEquals(Total(), vm.ui.review.pending)
        assertEquals(Total(1, 70_000_000), vm.ui.review.existing)
        assertEquals(listOf("$download/film.mkv"), vm.ui.review.all.filter { it.large }.map { it.path })
        assertTrue(vm.state.value.lastCheckedAt!! >= before)
        // Nothing is selected by being listed (SAFETY-10).
        assertEquals(emptyMap<String, Set<String>>(), vm.state.value.selections)
        // U1: the next start of the app knows it too, before any scan.
        assertEquals(vm.state.value.lastCheckedAt, p.app.maintenancePrefs.lastCheckedAt)
    }

    @Test
    fun `U1 after a cancelled scan nothing is called up to date until a scan finishes`() {
        val vm = known()
        p.scan(vm)
        assertTrue(vm.ui.upToDate)
        p.add("$download/app.apk", size = 5_000, mtime = recent)
        vm.scan()
        vm.cancelScan()
        TestApp.settle(150)
        assertEquals(ScanState.Idle, vm.state.value.scan)
        assertEquals(false, vm.ui.upToDate)
        // Working the lists out again doesn't bring the old answer back.
        vm.keepDownloads(setOf("$download/film.mkv"))
        await("the decision is saved") { vm.state.value.downloadsNotice != null }
        assertEquals(false, vm.ui.upToDate)
        p.scan(vm)
        assertTrue(vm.ui.upToDate)
        assertEquals(listOf("$download/app.apk"), vm.pending)
    }

    @Test
    fun `U3 a file that arrived waits, whatever else the scan found`() {
        val vm = withNewApk()
        assertEquals(false, vm.ui.firstLook)
        assertEquals(listOf("$download/app.apk"), vm.pending)
        assertEquals(Arrival.NEW, vm.ui.review.find("$download/app.apk")!!.entry!!.arrival)
        // The same item, with the same rule, as in the review lane.
        val item = vm.ui.review.waiting.single().item
        assertEquals(vm.state.value.summary!!.group(item.ruleId, Category.REVIEW)!!.items.single(), item)
    }

    @Test
    fun `T13 keep this version is remembered, and a changed file is asked about again`() {
        val vm = withNewApk()
        vm.open(Screen.Downloads)
        vm.select(Downloads.key, setOf("$download/app.apk"))
        val files = p.media.truth()
        vm.keepDownloads(setOf("$download/app.apk"))
        await("the decision is shown") { vm.state.value.downloadsNotice != null && vm.pending.isEmpty() }
        assertEquals(DownloadsNotice.Kind.KEPT, vm.state.value.downloadsNotice!!.kind)
        // Still on the same list, where nothing is selected any more.
        assertEquals(Screen.Downloads, vm.state.value.screens.last())
        assertEquals(emptyMap<String, Set<String>>(), vm.state.value.selections)
        assertEquals(DownloadState.KEPT, vm.ui.review.find("$download/app.apk")!!.state)
        assertEquals("a note of KeepClear's own; no file is touched", files, p.media.truth())
        assertNotNull(runBlocking { p.files.stat(KPath.Local("$download/app.apk")) })

        p.scan(vm)
        assertEquals(emptyList<String>(), vm.pending)
        // Still in the review lane: keeping a version here doesn't hide it there.
        assertNotNull(vm.state.value.summary!!.group("apk_files", Category.REVIEW))

        p.replace("$download/app.apk", size = 6_000, mtime = recent + 1_000)
        p.scan(vm)
        assertEquals(listOf("$download/app.apk"), vm.pending)
        assertEquals(Arrival.CHANGED, vm.ui.review.find("$download/app.apk")!!.entry!!.arrival)
    }

    @Test
    fun `T13 a decision made while the file was being replaced doesn't cover the new one`() {
        val vm = withNewApk()
        p.replace("$download/app.apk", size = 9_000, mtime = recent + 1_000)
        vm.keepDownloads(setOf("$download/app.apk"))
        await("the decision is saved") { vm.state.value.downloadsNotice != null }
        p.scan(vm)
        assertEquals(listOf("$download/app.apk"), vm.pending)
    }

    @Test
    fun `T13 a reminder comes back on its day without a new scan`() {
        val vm = withNewApk()
        val due = System.currentTimeMillis() + 1_500
        vm.laterDownloads(setOf("$download/app.apk"), due)
        await("the file is put off") { vm.ui.review.later.files == 1 }
        assertEquals(emptyList<String>(), vm.pending)
        assertEquals(due, vm.ui.review.nextDueAt)
        p.catalog.reset()
        while (System.currentTimeMillis() < due) TestApp.settle(50)
        vm.refresh()
        await("the file is back") { vm.pending == listOf("$download/app.apk") }
        assertEquals("no scan was needed", 0, p.catalog.rowsRead + p.catalog.membersRead)
        assertEquals(Total(), vm.ui.review.later)
    }

    @Test
    fun `undo gives every file back the decision it had before`() {
        val vm = withNewApk()
        p.add("$download/b.zip", mtime = recent)
        p.scan(vm)
        val due = System.currentTimeMillis() + 86_400_000
        vm.laterDownloads(setOf("$download/app.apk"), due)
        await("put off") { vm.pending == listOf("$download/b.zip") }
        val before = decisions()
        vm.keepDownloads(setOf("$download/b.zip"))
        await("kept") { vm.pending.isEmpty() }
        vm.undoDownloads(vm.state.value.downloadsNotice!!)
        await("undone") { vm.pending == listOf("$download/b.zip") }
        assertEquals(before, decisions())
        assertEquals(ReviewDecision.Kind.LATER, decisions().getValue("$download/app.apk").kind)
        assertNull(vm.state.value.downloadsNotice)
    }

    @Test
    fun `U5 a selected file that changed or went away isn't selected any more`() {
        val vm = withNewApk()
        p.add("$download/b.apk", mtime = recent)
        p.add("$download/c.apk", mtime = recent)
        p.scan(vm)
        val key = Downloads.key
        vm.select(key, setOf("$download/app.apk", "$download/b.apk", "$download/c.apk"))
        p.replace("$download/b.apk", size = 77, mtime = recent)
        p.remove("$download/c.apk")
        p.scan(vm)
        assertEquals(mapOf(key to setOf("$download/app.apk")), vm.state.value.selections)
    }

    @Test
    fun `a download goes to the trash by the usual way, and its undo stays in reach`() {
        if (!p.walks) return // Without All files access Android's own confirmation comes first (M12, tested there).
        val vm = withNewApk()
        val list = Screen.Downloads
        vm.open(list)
        val item = vm.ui.review.waiting.single().item
        // In trial mode nothing happens to the file, so it goes on waiting.
        vm.clean(listOf(item), userConfirmed(listOf(item.item.path)))
        await("the trial is over") { vm.state.value.cleanResult?.simulated == true }
        assertEquals(listOf(item.item.path), vm.pending)
        p.app.testMode.turnOff()
        vm.clean(listOf(item), userConfirmed(listOf(item.item.path)))
        await("it is in the trash") { vm.state.value.cleanResult?.done?.files == 1 }
        TestApp.settle(150)
        assertNull(runBlocking { p.files.stat(KPath.Local(item.item.path)) })
        assertEquals(Total(), vm.ui.review.pending)
        assertEquals("the result and its undo are shown where the user is", list, vm.state.value.screens.last())
        // Coming back to the app works the lists out again and must not close them.
        vm.refresh()
        TestApp.settle(150)
        assertEquals(list, vm.state.value.screens.last())
        assertEquals("30 days in the trash, never deleted for good", 1, vm.state.value.trash.entries.size)
    }

    @Test
    fun `T05 without access nothing that was found is shown, and the last full scan still is`() {
        val vm = withNewApk()
        val checked = vm.state.value.lastCheckedAt
        vm.open(Screen.Downloads)
        vm.open(Screen.Preview("$download/app.apk", Downloads.LIST, Category.REVIEW))
        vm.select(Downloads.key, setOf("$download/app.apk"))
        p.deny(*MaintenancePhone.MEDIA)
        p.allFiles(false)
        vm.refresh()
        await("the change is noticed") { vm.state.value.mediaAccess == MediaAccess.NONE }
        assertNull(vm.state.value.downloads)
        assertEquals(listOf<Screen>(Screen.Home), vm.state.value.screens)
        assertEquals("nothing stays selected", emptyMap<String, Set<String>>(), vm.state.value.selections)
        assertEquals(checked, vm.state.value.lastCheckedAt)
    }

    @Test
    fun `T09 a scan that couldn't be saved says so and isn't the last full one`() {
        val vm = withNewApk()
        val checked = vm.state.value.lastCheckedAt
        runBlocking {
            p.app.database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER full BEFORE INSERT ON inventory_stage BEGIN SELECT RAISE(ABORT, 'disk full'); END",
            )
        }
        p.add("$download/late.apk", mtime = recent)
        p.scan(vm)
        assertEquals(false, (vm.state.value.scan as ScanState.Done).complete)
        assertEquals(false, vm.ui.upToDate)
        assertEquals(checked, vm.state.value.lastCheckedAt)
    }

    @Test
    fun `T12 a decision that can't be saved says so and changes nothing`() {
        val vm = withNewApk()
        runBlocking {
            p.app.database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER full BEFORE INSERT ON review_decision BEGIN SELECT RAISE(ABORT, 'disk full'); END",
            )
        }
        vm.keepDownloads(setOf("$download/app.apk"))
        await("the failure is shown") { vm.state.value.downloadsNotice != null }
        assertEquals(DownloadsNotice.Kind.NOT_SAVED, vm.state.value.downloadsNotice!!.kind)
        assertEquals(listOf("$download/app.apk"), vm.pending)
    }

    @Test
    fun `later means the start of a day on the phone's own clock, also when the clock changes`() {
        val israel = ZoneId.of("Asia/Jerusalem")
        // 25 March 2027, 15:30; the clock moves forward on the 26th.
        val now = java.time.ZonedDateTime.of(2027, 3, 25, 15, 30, 0, 0, israel).toInstant().toEpochMilli()

        fun due(c: LaterChoice) = java.time.Instant.ofEpochMilli(c.dueAt(now, israel)).atZone(israel).toLocalDateTime()
        assertEquals("2027-03-26T00:00", due(LaterChoice.TOMORROW).toString())
        assertEquals("2027-04-01T00:00", due(LaterChoice.WEEK).toString())
        assertEquals("2027-04-24T00:00", due(LaterChoice.MONTH).toString())
    }

    /** The newest decision is saved and shown in the list. */
    private fun HomeViewModel.stateOf(path: String) = ui.review.find(path)!!.state

    @Test
    fun `S11b a decision can be taken back on a later day too, and that can be undone`() {
        val vm = withNewApk()
        val apk = "$download/app.apk"
        vm.keepDownloads(setOf(apk))
        await("kept") { vm.stateOf(apk) == DownloadState.KEPT }
        vm.dismissDownloadsNotice()
        p.scan(vm)
        vm.forgetDecision(apk)
        await("asked about again") { vm.stateOf(apk) == DownloadState.NEW }
        assertEquals(DownloadsNotice.Kind.NO_DECISION, vm.state.value.downloadsNotice!!.kind)
        vm.undoDownloads(vm.state.value.downloadsNotice!!)
        await("kept again") { vm.stateOf(apk) == DownloadState.KEPT }
        vm.laterDownloads(setOf(apk), System.currentTimeMillis() + 86_400_000)
        await("put off") { vm.stateOf(apk) == DownloadState.LATER }
        vm.forgetDecision(apk)
        await("waits again") { vm.stateOf(apk) == DownloadState.NEW }
        assertEquals(DownloadsNotice.Kind.NO_REMINDER, vm.state.value.downloadsNotice!!.kind)
        assertEquals(emptyMap<String, ReviewDecision>(), decisions())
    }

    @Test
    fun `S11b what is no candidate is listed but can't be decided about`() {
        val vm = withNewApk()
        vm.keep("$download/app.apk")
        p.scan(vm)
        assertEquals(DownloadState.NOT_REVIEWED, vm.stateOf("$download/app.apk"))
        assertEquals(emptyList<String>(), vm.pending)
        vm.keepDownloads(setOf("$download/app.apk"))
        vm.laterDownloads(setOf("$download/app.apk"), Long.MAX_VALUE)
        TestApp.settle(150)
        assertEquals(emptyMap<String, ReviewDecision>(), decisions())
    }

    @Test
    fun `S11b an open file closes, back to the list, when it isn't there any more`() {
        val vm = withNewApk()
        val file = Screen.Preview("$download/app.apk", Downloads.LIST, Category.REVIEW)
        vm.open(Screen.Downloads)
        vm.open(file)
        p.add("$download/b.zip", mtime = recent)
        p.scan(vm)
        assertEquals("another file changes nothing here", file, vm.state.value.screens.last())
        p.remove("$download/app.apk")
        p.scan(vm)
        assertEquals(Screen.Downloads, vm.state.value.screens.last())
    }

    @Test
    fun `S11b leaving the list drops what was selected in it, and opening a file doesn't`() {
        val vm = withNewApk()
        vm.open(Screen.Downloads)
        vm.select(Downloads.key, setOf("$download/app.apk"))
        vm.open(Screen.Preview("$download/app.apk", Downloads.LIST, Category.REVIEW))
        vm.back()
        assertEquals(mapOf(Downloads.key to setOf("$download/app.apk")), vm.state.value.selections)
        vm.back()
        assertEquals(emptyMap<String, Set<String>>(), vm.state.value.selections)
    }
}
