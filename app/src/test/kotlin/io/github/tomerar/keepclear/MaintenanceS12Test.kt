// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.KindChange
import io.github.tomerar.keepclear.engine.classify.KindHistoryFormat
import io.github.tomerar.keepclear.engine.classify.SuggestionKind
import io.github.tomerar.keepclear.engine.classify.Suggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Maintenance S12 on Home's real ViewModel, in both flavors: suggestions follow the last scan and the user's decisions
 * and change nothing, and growth by kind is never read out of a change of access.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS12Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val kinds = Memory()
    private val mb = 1_000_000L
    private val shot = "$ROOT/Pictures/Screenshots/1.png"

    private class Memory(var text: String? = null) : ActivityHistory.Backend {
        override fun read(): String? = text

        override fun write(text: String) {
            this.text = text
        }
    }

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        p.app.kindBackend = kinds
        p.add(shot, 90 * mb, mime = "image/png")
        p.add("$ROOT/DCIM/Camera/beach.jpg", 200 * mb, mime = "image/jpeg")
        p.add("$ROOT/Download/clip.mp4", 70 * mb, mime = "video/mp4")
    }

    @After
    fun tearDown() = p.close()

    private fun scanned(): HomeViewModel = p.home().also {
        it.refresh()
        p.awaitShown(it)
    }

    private fun HomeViewModel.suggested(): Suggestions = state.value.suggestions(System.currentTimeMillis())!!

    private fun HomeViewModel.kinds() = suggested().list.map { it.kind }

    /** As if the stored days had been [days] days ago. */
    private fun age(days: Int) {
        kinds.text = KindHistoryFormat.write(
            KindHistoryFormat.read(kinds.text).map { it.copy(day = it.day - days, at = it.at - days * 86_400_000L) },
        )
    }

    /** KeepClear starts again on the same phone, with what it had stored. */
    private fun again(): HomeViewModel {
        val before = p
        p = MaintenancePhone(tmp.newFolder(), earlier = before)
        before.close()
        p.app.kindBackend = kinds
        return scanned()
    }

    @Test
    fun `suggestions come from the scan, follow a decision, and select nothing`() {
        val vm = scanned()
        assertEquals(
            listOf(SuggestionKind.OLDER_DOWNLOADS, SuggestionKind.GROUP, SuggestionKind.BACK_UP),
            vm.kinds(),
        )
        assertNull("no goal, so nothing is missing", vm.suggested().goal)
        val before = vm.state.value.summary
        vm.keepDownloads(setOf("$ROOT/Download/clip.mp4"))
        TestApp.awaitMain("the download was decided about") { SuggestionKind.OLDER_DOWNLOADS !in vm.kinds() }
        vm.remindLater(shot, System.currentTimeMillis() + 86_400_000L)
        TestApp.awaitMain("the screenshot was put off") { vm.kinds() == listOf(SuggestionKind.BACK_UP) }
        assertEquals("the lanes are as they were", before, vm.state.value.summary)
        assertEquals(emptyMap<String, Set<String>>(), vm.state.value.selections)
        assertEquals(3, p.media.truth().size)
        assertTrue("nothing went to the trash", vm.state.value.trash.entries.isEmpty())
    }

    @Test
    fun `growth by kind is between two complete scans a week apart, and a reason to back up`() {
        assertEquals(KindChange.TooEarly, scanned().state.value.kindChange)
        age(9)
        p.add("$ROOT/DCIM/Camera/film.mp4", 400 * mb, mime = "video/mp4")
        p.remove(shot)
        val vm = again()
        val change = vm.state.value.kindChange as KindChange.Between
        assertEquals(9, change.to - change.from)
        assertEquals(listOf(FileType.VIDEOS to 400 * mb, FileType.PHOTOS to -90 * mb), change.changes)
        val backup = vm.suggested().list.single { it.kind == SuggestionKind.BACK_UP }
        assertEquals(310 * mb, backup.grewBy)
        assertNull("a copy frees nothing", backup.upTo)
        assertFalse("numbers only", "Camera" in kinds.text!! || "/" in kinds.text!!)
    }

    @Test
    fun `access taken back hides it all, and other access is never read as files gone`() {
        scanned()
        age(9)
        val vm = again()
        assertTrue(vm.state.value.kindChange is KindChange.Between)
        if (p.walks) p.allFiles(false) else p.deny(Manifest.permission.READ_MEDIA_VIDEO)
        vm.refresh()
        p.awaitShown(vm)
        // Play: MediaStore's videos can't be seen now, so this is another access too, or none to scan with.
        val change = vm.state.value.kindChange
        assertFalse("$change", change is KindChange.Between)

        p.deny(*MaintenancePhone.MEDIA)
        vm.refresh()
        TestApp.awaitMain("nothing is shown") { vm.state.value.summary == null }
        assertNull(vm.state.value.kindChange)
        assertNull(vm.state.value.suggestions(0))
    }

    @Test
    fun `with selected photos only no day is kept`() {
        if (p.walks) p.allFiles(false)
        p.deny(*MaintenancePhone.MEDIA)
        p.grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val vm = scanned()
        assertEquals(KindChange.OnlyChosen, vm.state.value.kindChange)
        assertNull(kinds.text)
    }

    @Test
    fun `clearing the measurements clears the sizes by kind too`() {
        scanned()
        age(9)
        val vm = again()
        assertEquals(2, KindHistoryFormat.read(kinds.text).size)
        vm.clearSpaceHistory()
        TestApp.awaitMain("cleared") { vm.state.value.kindChange == KindChange.TooEarly }
        assertEquals("only what is on the screen now", 1, KindHistoryFormat.read(kinds.text).size)
    }

    @Test
    fun `sorting the files of an old scan again is not another look at the phone`() {
        val vm = scanned()
        val measured = KindHistoryFormat.read(kinds.text)
        TestApp.awaitMain("what waits was counted") { p.app.maintenance.waiting != null }
        val counted = p.app.maintenance.waiting
        TestApp.settle(50)
        vm.keep(shot)
        TestApp.awaitMain("classified again") {
            vm.state.value.summary!!.groups(Category.PROTECTED).any { g -> g.items.any { it.item.path == shot } }
        }
        TestApp.settle(50)
        assertEquals("the day and the time of the scan", measured, KindHistoryFormat.read(kinds.text))
        assertEquals("the weekly summary's count is of that scan too", counted, p.app.maintenance.waiting)
    }

    @Test
    fun `a scan that was stopped is no day's number`() {
        val vm = scanned()
        vm.cancelScan()
        kinds.text = null
        vm.keep(shot)
        TestApp.awaitMain("classified again") {
            vm.state.value.summary!!.groups(Category.PROTECTED).any { g -> g.items.any { it.item.path == shot } }
        }
        TestApp.settle(50)
        assertNull("nothing new was saved", kinds.text)
    }
}
