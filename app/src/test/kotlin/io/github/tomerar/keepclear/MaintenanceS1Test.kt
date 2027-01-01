// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.scan.MediaRow
import io.github.tomerar.keepclear.engine.scan.MediaSource
import io.github.tomerar.keepclear.engine.scan.MediaUnavailableException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

/**
 * Maintenance plan S1 on Home's real ViewModel: names found with an access that was taken back leave the screen at
 * once (U7, T05), and a MediaStore that can't answer never passes for an empty phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS1Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestApp
    private val media = arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO,
    )
    private val shadow get() = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

    private val shots = "/storage/emulated/0/Pictures/Screenshots"
    private val rows = (1L..3).map {
        MediaRow(it, "external_primary", "$shots/$it.png", 1_000 * it, 1_000, "image/png", it == 2L, false, it)
    }

    @After
    fun tearDown() {
        if (::t.isInitialized) t.close()
    }

    private fun home(source: MediaSource): HomeViewModel {
        t = TestApp(tmp.newFolder("phone"))
        t.app.mediaSourceOverride = source
        // 64 GB with 16 GB free: below 500 MB KeepClear saves no scan at all (LOW-1).
        ShadowStatFs.registerStats(t.app.filesDir, 16_000_000, 4_000_000, 4_000_000)
        shadow.grantPermissions(*media)
        return t.viewModel(HomeViewModel::class.java).also { it.refresh() }
    }

    private fun HomeUiState.names() = summary?.groups?.flatMap { it.items }?.map { it.item.path }.orEmpty()

    @Test
    fun `taking access back removes names, selections and open previews at once (U7)`() {
        val vm = home { rows }
        TestApp.awaitMain("classified") { vm.state.value.summary != null }
        assertEquals(rows.map { it.path }.toSet(), vm.state.value.names().toSet())
        val rule = vm.state.value.summary!!.groups(Category.REVIEW).first().ruleId
        vm.open(Screen.Group(rule, Category.REVIEW))
        vm.select(GroupKey.of(rule, Category.REVIEW), setOf(rows[0].path))
        vm.open(Screen.Preview(rows[0].path, rule, Category.REVIEW))

        shadow.denyPermissions(*media)
        vm.refresh()
        TestApp.awaitMain("access read again") { vm.state.value.mediaAccess == MediaAccess.NONE }
        val s = vm.state.value
        assertNull(s.summary)
        assertEquals(emptyMap<String, Set<String>>(), s.selections)
        assertEquals(listOf(Screen.Home), s.screens)
        assertEquals(ScanState.Idle, s.scan)
        // A late classification or a user choice can't bring the names back.
        vm.keep("$shots/other.png")
        TestApp.settle(500)
        assertNull(vm.state.value.summary)

        shadow.grantPermissions(*media)
        vm.refresh()
        TestApp.awaitMain("scanned again with access") { vm.state.value.summary != null }
        assertEquals(rows.size, vm.state.value.names().size)
    }

    @Test
    fun `less access than before hides the old result even while some remains`() {
        val vm = home { rows }
        TestApp.awaitMain("classified") { vm.state.value.summary != null }
        vm.cancelScan() // nothing scans again by itself: what is shown after the change is what the change left
        shadow.denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        vm.refresh()
        TestApp.awaitMain("access read again") { vm.state.value.mediaAccess == MediaAccess.PARTIAL }
        assertNull(vm.state.value.summary)
    }

    @Test
    fun `losing photos while music stays allowed hides the photos, although both are partial access (PR 80 review)`() {
        val vm = home { rows }
        TestApp.awaitMain("classified") { vm.state.value.summary != null }
        shadow.denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        vm.refresh()
        TestApp.awaitMain("scanned with partial access") {
            vm.state.value.mediaAccess == MediaAccess.PARTIAL && vm.state.value.summary != null
        }
        vm.cancelScan() // nothing scans again by itself: what is shown after the change is what the change left
        shadow.denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        vm.refresh()
        TestApp.awaitMain("access read again") { vm.state.value.mediaGrants.size == 1 }
        assertEquals(MediaAccess.PARTIAL, vm.state.value.mediaAccess)
        assertNull(vm.state.value.summary)
    }

    @Test
    fun `a MediaStore that can't answer is shown as incomplete and leaves the saved index alone (T05)`() {
        var broken = false
        val vm = home { if (broken) throw MediaUnavailableException("no cursor") else rows }
        TestApp.awaitMain("first scan saved") {
            (vm.state.value.scan as? ScanState.Done)?.complete == true && vm.state.value.summary != null
        }
        val saved = runBlocking { t.app.scanIndex.favourites(rows.map { it.path }) }
        assertEquals(mapOf(rows[0].path to false, rows[1].path to true, rows[2].path to false), saved)
        broken = true
        vm.scan()
        TestApp.awaitMain("second scan ended") { (vm.state.value.scan as? ScanState.Done)?.complete == false }
        assertEquals(saved, runBlocking { t.app.scanIndex.favourites(rows.map { it.path }) })
    }

    @Test
    fun `more access is not a reason to hide anything`() {
        val some = HomeUiState(mediaAccess = MediaAccess.PARTIAL, allFiles = false, grantedFolders = listOf("/a"))
        assertFalse(AccessChange.reduced(some, some))
        assertFalse(AccessChange.reduced(some, some.copy(mediaAccess = MediaAccess.FULL, allFiles = true)))
        assertFalse(AccessChange.reduced(HomeUiState(), some))
        assertTrue(AccessChange.reduced(some, some.copy(grantedFolders = emptyList())))
        assertTrue(AccessChange.reduced(some.copy(allFiles = true), some))
        assertTrue(AccessChange.reduced(some, some.copy(mediaAccess = MediaAccess.NONE)))
        assertNotNull(AccessChange.hideResults(some).grantedFolders)
    }
}
