// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.classify.SpaceGoal
import io.github.tomerar.keepclear.engine.classify.SpaceTrend
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.ZoneId

/** Maintenance S6 on Home's real ViewModel, in both flavors: one measurement a day, the goal and the reset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS6Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val gb = SpaceGoal.GB
    private val day = 86_400_000L
    private val utc = ZoneId.of("UTC")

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
    }

    @After
    fun tearDown() = p.close()

    private fun HomeViewModel.measured(what: String, condition: (SpaceUi) -> Boolean) =
        TestApp.awaitMain(what) { state.value.space?.let(condition) == true }

    @Test
    fun `a visit measures today once, and the goal is only what is missing`() {
        p.add("$ROOT/Download/app.apk", size = 5_000)
        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        val free = vm.state.value.freeBytes
        assertEquals(listOf(free), vm.state.value.space!!.samples.map { it.free })
        assertNull("no goal unless the user sets one", vm.state.value.space!!.goal)
        assertNull(vm.state.value.goalGap)

        p.free(blocks = 3_000_000)
        vm.refresh()
        vm.measured("the later measurement replaces the one before") { s -> s.samples.single().free < free }

        vm.setGoal(30 * gb)
        vm.measured("the goal is shown") { it.goal == 30 * gb }
        assertEquals(30 * gb - vm.state.value.freeBytes, vm.state.value.goalGap)
        assertEquals("a goal selects nothing", emptyMap<String, Set<String>>(), vm.state.value.selections)
        assertEquals(1, vm.state.value.summary!!.total(Category.REVIEW).files)

        // T14: more than the phone has is no goal, and the old one stays.
        vm.setGoal(vm.state.value.totalBytes + 1)
        vm.setGoal(-1)
        TestApp.settle(50)
        assertEquals(30 * gb, p.app.maintenancePrefs.goalBytes)

        vm.setGoal(null)
        vm.measured("the goal is gone") { it.goal == null }
        assertNull(p.app.maintenancePrefs.goalBytes)
    }

    @Test
    fun `clearing the measurements starts from today and keeps the goal and what KeepClear did`() {
        val now = System.currentTimeMillis()
        for (i in 9 downTo 1) p.app.spaceStore.record((20L + i) * gb, 64 * gb, now - i * day, ZoneId.systemDefault())
        p.app.maintenancePrefs.goalBytes = 10 * gb
        val events = p.app.history.state.value.events
        val vm = p.home()
        vm.refresh()
        vm.measured("the days are shown") { it.samples.size == 10 || it.samples.size == 9 }
        vm.clearSpaceHistory()
        vm.measured("only today is left") { it.samples.size == 1 }
        assertEquals(10 * gb, vm.state.value.space!!.goal)
        assertEquals(events, p.app.history.state.value.events)
    }

    @Test
    fun `T14 the screen's own day decides, and the trend never outlives its days`() {
        val store = SpaceStore(Memory())
        val start = 1_750_000_000_000L
        repeat(11) { store.record((60L - 2 * it) * gb, 128 * gb, start + it * day, utc) }
        val now = start + 10 * day
        val ui = SpaceUi.of(store.load(), 30 * gb, now, utc)
        assertEquals(SpaceTrend.GoingDown(2 * gb, 11, 5..5), ui.trend)
        // Nobody opened KeepClear for three weeks: nothing is said about now.
        assertEquals(SpaceTrend.TooFewDays(0, 7), SpaceUi.of(store.load(), 30 * gb, now + 21 * day, utc).trend)
    }

    @Test
    fun `a full disk or a broken file costs the measurements, never the screen`() {
        val memory = Memory(text = "keepclear-space v=1\nnot|a|line\n")
        val store = SpaceStore(memory)
        assertEquals(emptyList<Any>(), store.load())
        memory.full = true
        assertEquals(1, store.record(5 * gb, 64 * gb, day, utc).size)
        assertEquals("still right until the app closes", 1, store.load().size)
        memory.full = false
        store.record(4 * gb, 64 * gb, 2 * day, utc)
        assertEquals(2, SpaceStore(memory).load().size)
        val unreadable = SpaceStore(object : ActivityHistory.Backend {
            override fun read(): String = throw IOException("gone")

            override fun write(text: String) = throw IOException("gone")
        })
        assertEquals(1, unreadable.record(5 * gb, 64 * gb, day, utc).size)
    }

    @Test
    fun `the file holds numbers only`() {
        p.add("$ROOT/Download/private-name.pdf", size = 5_000)
        val memory = Memory()
        p.app.spaceBackend = memory
        val vm = p.home()
        vm.refresh()
        p.awaitShown(vm)
        assertTrue(memory.text!!.matches(Regex("keepclear-space v=1\n(\\d+\\|\\d+\\|\\d+\\|\\d+\\|\\d+\n)+")))
    }
}
