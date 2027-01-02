// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.MaintenancePhone.Companion.MEDIA
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.engine.classify.FileGroup
import io.github.tomerar.keepclear.engine.classify.FilePlace
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.GroupRule
import io.github.tomerar.keepclear.engine.classify.GroupRulesFormat
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** Maintenance S8b on the real scan and ViewModels, in both flavors: the user's groups only show files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS8bTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val memory = Memory()
    private val day = 86_400_000L
    private val old = "$ROOT/DCIM/Camera/beach.jpg"
    private val small = "$ROOT/DCIM/Camera/cat.jpg"
    private val song = "$ROOT/Music/song.mp3"

    /** In memory, and a full disk when [full]. */
    private class Memory(var text: String? = null, var full: Boolean = false) : ActivityHistory.Backend {
        override fun read(): String? = text

        override fun write(text: String) {
            if (full) throw IOException("disk full")
            this.text = text
        }
    }

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        p.app.groupsBackend = memory
        p.add(old, size = 9_000, mime = "image/jpeg", favorite = true)
        p.add(small, size = 2_000, mime = "image/jpeg")
        p.add(song, size = 5_000, mime = "audio/mpeg")
    }

    @After
    fun tearDown() = p.close()

    private fun scanned(): Pair<HomeViewModel, FileGroupsViewModel> {
        val home = p.home()
        home.refresh()
        p.awaitShown(home)
        val groups = p.viewModel(FileGroupsViewModel::class.java)
        groups.show(home.state.value.summary)
        groups.until("the groups are loaded") { it.loaded && it.scanned }
        return home to groups
    }

    private fun FileGroupsViewModel.until(what: String, condition: (FileGroupsUi) -> Boolean) =
        TestApp.awaitMain(what) { condition(state.value) }

    private fun FileGroup.paths() = items.map { it.item.path }

    private val photos = GroupRule("", "  Photos ", types = setOf(FileType.PHOTOS))

    private fun stored() = (GroupRulesFormat.read(memory.text) as GroupRulesFormat.Read.Ok).rules

    private fun truth() = p.media.truth().map { Triple(it.path, it.size, it.mtimeMillis) }

    @Test
    fun `a group shows what matches, can be edited, turned off and removed, and no file changes`() {
        val before = truth()
        val (home, vm) = scanned()
        assertTrue("nothing until the user makes one", vm.state.value.groups.isEmpty())
        vm.save(photos)
        vm.until("the photos are shown") { it.groups.singleOrNull()?.items?.size == 2 }
        val made = vm.state.value.groups.single()
        assertEquals("Photos", made.rule.name)
        assertEquals("largest first", listOf(old, small), made.paths())
        assertEquals(Total(2, 11_000), made.total)

        vm.save(made.rule.copy(minBytes = 5_000))
        vm.until("the edited rule") { it.groups.singleOrNull()?.items?.size == 1 }
        assertEquals("still the same group", made.rule.id, vm.state.value.groups.single().rule.id)

        vm.switch(made.rule.id, false)
        vm.until("turned off") { it.groups.single().items.isEmpty() && !it.groups.single().rule.enabled }
        vm.switch(made.rule.id, true)
        vm.until("on again") { it.groups.single().items.size == 1 }

        vm.remove(made.rule.id)
        vm.until("removed") { it.groups.isEmpty() }
        assertEquals(emptyList<GroupRule>(), stored())
        assertEquals("no file moved, changed or went away", before, truth())
        assertTrue(home.state.value.selections.isEmpty())
    }

    @Test
    fun `a file in two groups counts once together`() {
        val (_, vm) = scanned()
        vm.save(photos)
        vm.save(GroupRule("", "Camera", place = FilePlace.CAMERA))
        vm.until("both") { it.groups.size == 2 && it.groups.all { g -> g.items.size == 2 } }
        assertEquals(Total(2, 11_000), vm.state.value.together)
    }

    @Test
    fun `a file taken out stays out after a restart, and a reset brings all of them back`() {
        val (home, vm) = scanned()
        vm.save(photos)
        vm.until("shown") { it.groups.singleOrNull()?.items?.size == 2 }
        val id = vm.state.value.groups.single().rule.id
        vm.exclude(id, old)
        vm.exclude(id, small)
        vm.until("out") { it.groups.single().items.isEmpty() }
        assertEquals(setOf(old, small), stored().single().excluded)

        val again = FileGroupsViewModel(p.app)
        again.show(home.state.value.summary)
        again.until("read again") { it.groups.singleOrNull()?.excluded?.size == 2 }
        again.include(id, small)
        again.until("one is back") { it.groups.single().paths() == listOf(small) }
        again.reset(id)
        again.until("all are back") { it.groups.single().paths() == listOf(old, small) }
    }

    @Test
    fun `a reminder belongs to one version, comes when it is due, and can be taken back`() {
        val (home, vm) = scanned()
        vm.save(photos)
        vm.until("shown") { it.groups.singleOrNull()?.items?.size == 2 }
        val at = System.currentTimeMillis() + 7 * day
        home.remindLater(old, at)
        TestApp.awaitMain("noted") { home.state.value.downloadsNotice?.kind == DownloadsNotice.Kind.LATER }
        TestApp.awaitMain("told") { home.state.value.decisionsVersion > 0 }
        vm.look()
        vm.until("the day is shown") { it.dueAt == mapOf(old to at) }
        assertEquals("not yet", 0, vm.state.value.due)

        // Its day came.
        val past = System.currentTimeMillis() - day
        val version = ContentVersion.of(vm.state.value.groups.single().items.first { it.item.path == old }.item)
        val due = ReviewDecision(old, version, ReviewDecision.Kind.LATER, past - day, past)
        runBlocking { p.app.reviewDecisions.put(listOf(due)) }
        vm.look()
        vm.until("due") { it.due == 1 && it.groups.single().due == setOf(old) }

        home.forgetReminder(old)
        TestApp.awaitMain("removed") { home.state.value.downloadsNotice?.kind == DownloadsNotice.Kind.NO_REMINDER }
        vm.look()
        vm.until("no reminder") { it.due == 0 }
        home.undoDownloads(home.state.value.downloadsNotice!!)
        TestApp.awaitMain("back") { runBlocking { p.app.reviewDecisions.all()[old] == due } }

        // Other content under the same name: the reminder was about the old one.
        p.replace(old, size = 9_500, mtime = past)
        p.scan(home)
        vm.show(home.state.value.summary)
        vm.until("the new version") { it.groups.single().items.first().item.size == 9_500L }
        assertEquals(0, vm.state.value.due)
    }

    @Test
    fun `access taken back hides every file, and the groups stay`() {
        val (home, vm) = scanned()
        vm.save(photos)
        vm.until("shown") { it.groups.singleOrNull()?.items?.size == 2 }
        vm.preview(photos)
        vm.until("previewed") { it.preview?.items?.size == 2 }
        if (p.walks) p.allFiles(false)
        p.deny(*MEDIA)
        home.refresh()
        TestApp.awaitMain("nothing is shown") { home.state.value.summary == null }
        vm.show(home.state.value.summary)
        assertNull("at once", vm.state.value.preview)
        assertTrue("at once", vm.state.value.groups.all { it.items.isEmpty() && it.excluded.isEmpty() })
        TestApp.settle(50)
        assertEquals("Photos", vm.state.value.groups.single().rule.name)
        assertFalse(vm.state.value.scanned)
        assertEquals(Total(), vm.state.value.together)
    }

    @Test
    fun `a change that couldn't be saved says so and shows what is really saved`() {
        val (_, vm) = scanned()
        vm.save(photos)
        vm.until("shown") { it.groups.size == 1 }
        memory.full = true
        vm.remove(vm.state.value.groups.single().rule.id)
        vm.until("said") { it.notSaved }
        assertEquals(1, vm.state.value.groups.size)
        memory.full = false
        vm.remove(vm.state.value.groups.single().rule.id)
        vm.until("gone") { it.groups.isEmpty() && !it.notSaved }
    }

    @Test
    fun `groups that can't be read are kept until the user starts over`() {
        val newer = """{"v":9,"groups":[]}"""
        memory.text = newer
        val (_, vm) = scanned()
        assertTrue(vm.state.value.unreadable)
        vm.save(photos)
        TestApp.settle(50)
        assertEquals("not written over", newer, memory.text)
        vm.startOver()
        vm.until("empty") { !it.unreadable }
        vm.save(photos)
        vm.until("works again") { it.groups.size == 1 }
        // Starting over is only for a list that can't be read.
        vm.startOver()
        TestApp.settle(50)
        assertEquals(1, stored().size)
    }

    @Test
    fun `a rule that says nothing or a list that is full is never saved`() {
        val (_, vm) = scanned()
        vm.save(GroupRule("", "Everything"))
        vm.save(photos.copy(name = "   "))
        TestApp.settle(50)
        assertNull(memory.text)
        memory.text = GroupRulesFormat.write(
            (1..GroupRule.MAX_RULES).map { GroupRule("$it", "g$it", place = FilePlace.CAMERA) },
        )
        vm.save(photos)
        TestApp.settle(50)
        assertEquals(GroupRule.MAX_RULES, stored().size)
        assertNotEquals("Photos", stored().last().name)
    }

    @Test
    fun `the preview follows the form and saves nothing`() {
        val (_, vm) = scanned()
        vm.preview(photos)
        vm.until("two photos") { it.preview?.items?.size == 2 }
        vm.preview(photos.copy(nameHas = "cat"))
        vm.until("one of them") { it.preview?.items?.map { i -> i.item.path } == listOf(small) }
        vm.preview(null)
        assertNull(vm.state.value.preview)
        assertNull(memory.text)
    }

    @Test
    fun `an open form follows the next scan, also one that comes after it was opened`() {
        val (home, vm) = scanned()
        val summary = home.state.value.summary
        vm.show(null)
        vm.preview(photos)
        assertNull(vm.state.value.preview)
        vm.show(summary)
        vm.until("two photos") { it.preview?.items?.size == 2 }
        p.remove(small)
        p.scan(home)
        vm.show(home.state.value.summary)
        vm.until("one is gone") { it.preview?.items?.size == 1 }
        vm.preview(null)
        vm.show(summary)
        TestApp.settle(50)
        assertNull("the form is closed", vm.state.value.preview)
    }

    @Test
    fun `the saved file holds the rules, never what matched`() {
        val (_, vm) = scanned()
        vm.save(photos)
        vm.until("shown") { it.groups.singleOrNull()?.items?.size == 2 }
        assertFalse(memory.text!!.contains("beach") || memory.text!!.contains("DCIM"))
    }
}
