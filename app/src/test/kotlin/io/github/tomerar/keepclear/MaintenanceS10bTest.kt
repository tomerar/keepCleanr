// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.graphics.Bitmap
import android.os.CancellationSignal
import android.util.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.MaintenancePhone.Companion.OLD
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.gallery.GalleryScope
import io.github.tomerar.keepclear.engine.scan.ScanItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.github.tomerar.keepclear.core.i18n.R as S

/**
 * S10b: photos found by walking folders (All files access; the `foss` build only) are compared like the others, and
 * nothing of theirs can be chosen. What the reader itself refuses is in `WalkedPhotosTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS10bTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val fakes = GalleryFakes()
    private val memory = "$ROOT/DCIM/Camera/beach.jpg"
    private val saved = "$ROOT/Download/beach.jpg"
    private val again = "$ROOT/Download/beach (1).jpg"

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        p.app.galleryFactory = { fakes.coordinator() }
        p.add(memory, 9_000_000, mime = "image/jpeg")
        p.add(saved, 3_000_000, mime = "image/jpeg")
        p.add(again, 3_000_000, OLD + 60_000, mime = "image/jpeg")
        listOf(memory, saved, again).forEach { fakes.family[it] = 0 }
    }

    @After
    fun tearDown() = p.close()

    private fun scanned(): HomeViewModel = p.home().also {
        it.refresh()
        p.awaitShown(it)
    }

    private fun compared(home: HomeViewModel, gallery: GalleryViewModel): GalleryUi {
        gallery.controller.start(home.state.value.summary, scanComplete = true)
        TestApp.settle(20)
        TestApp.awaitMain("compared") { gallery.state.value.phase == GalleryPhase.DONE }
        return gallery.state.value
    }

    private fun GalleryUi.paths() = groups.map { g -> g.members.map { it.item.item.path }.toSet() }.toSet()

    @Test
    fun `All files access gives the same groups, for looking only`() {
        assumeTrue("only foss can walk folders", p.walks)
        fakes.scope.scope = GalleryScope.ALL_FILES
        val gallery = p.viewModel(GalleryViewModel::class.java)
        val ui = compared(scanned(), gallery)
        val group = ui.groups.single()
        assertTrue("found by walking", group.members.all { it.item.item.ref is KPath.Local })
        assertEquals(setOf(setOf(memory, saved, again)), ui.paths())
        assertTrue(group.onlyLook)
        assertEquals(emptySet<String>(), group.choosable)
        gallery.controller.toggleChoice(group.id, saved)
        assertEquals("a tap chooses nothing", emptySet<String>(), gallery.state.value.groups.single().chosen)
        assertNull(gallery.controller.disposal(group.id))
    }

    @Test
    fun `a choice made before All files access is gone after it`() {
        assumeTrue("only foss can walk folders", p.walks)
        p.allFiles(false)
        val home = scanned()
        val gallery = p.viewModel(GalleryViewModel::class.java)
        val group = compared(home, gallery).groups.single()
        gallery.controller.toggleChoice(group.id, saved)
        assertEquals(setOf(saved), gallery.state.value.groups.single().chosen)
        p.allFiles(true)
        // Coming back from Android's settings: KeepClear looks at its access again, and scans.
        home.refresh()
        p.awaitShown(home)
        val refs = home.state.value.summary!!.groups.flatMap { it.items }.map { it.item.ref }
        assertTrue("the new scan walked the folders", refs.all { it is KPath.Local })
        gallery.controller.sync(home.state.value.summary)
        TestApp.settle(200)
        assertTrue(gallery.state.value.groups.all { it.chosen.isEmpty() && it.choosable.isEmpty() })
        assertNull(gallery.controller.disposal(group.id))
    }

    @Test
    fun `a photo that shares a group with a walked one can't be chosen in another group either`() {
        val (a, b, c) = (1..3).map { GalleryFakes.photo(it) }
        val walked = GalleryFakes.walked(c)
        val items = listOf(a, b, walked)
        val progress = runBlocking {
            items.forEach { fakes.family[it.item.path] = 1 }
            fakes.coordinator().start(
                io.github.tomerar.keepclear.core.gallery.GallerySnapshot("scan", items, true) {
                    io.github.tomerar.keepclear.core.gallery.GalleryExclusions(
                        io.github.tomerar.keepclear.core.safety.ProtectedPaths(),
                    )
                },
            )!!
        }
        val group = GalleryUi.of(progress, GalleryUi.keyed(items)).groups.single()
        assertEquals(3, group.members.size)
        assertEquals(emptySet<String>(), group.choosable)
        val stale = mapOf(group.id to (group.version to setOf(a.item.path)))
        assertEquals(
            "nor does an older choice survive",
            emptySet<String>(),
            GalleryUi.of(progress, GalleryUi.keyed(items), chosen = stale).groups.single().chosen,
        )
    }

    @Test
    fun `a photo replaced under the same name and date shows its new picture`(): Unit = runBlocking {
        val loader = object : ThumbnailLoader(null) {
            override fun decode(item: ScanItem, size: Size, signal: CancellationSignal): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        val before = GalleryFakes.photo(1).item
        val first = loader.load(before, 64)
        assertSame(first, loader.load(before, 64))
        assertNotSame(first, loader.load(before.copy(size = before.size + 1), 64))
    }
}

/** S10b: what the group says and offers when it is for looking only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class MaintenanceS10bScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun str(id: Int) = context.getString(id)

    private fun show(group: GalleryGroupUi, actions: GalleryActions = GalleryActions()) {
        compose.setContent { KeepClearTheme(reducedMotion = true) { GalleryGroupScreen(group, actions, onBack = {}) } }
        compose.waitForIdle()
    }

    @Test
    fun `it says so, offers no choice, and a tap shows the photo larger`() {
        val opened = mutableListOf<String>()
        val toggled = mutableListOf<String>()
        show(
            GallerySamples.lookOnly,
            GalleryActions(
                onOpenPhoto = { opened += it.item.path },
                onToggleChoice = { _, path -> toggled += path },
            ),
        )
        val tile = compose.onNodeWithTag("galleryMember_0")
        assertTrue(tile.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role) != Role.Checkbox)
        tile.performClick()
        compose.waitForIdle()
        assertEquals(listOf(GallerySamples.lookOnly.members[0].item.item.path), opened)
        assertEquals(emptyList<String>(), toggled)
        compose.onNodeWithTag(GALLERY_GROUP_TAG).performScrollToNode(hasText(str(S.string.gallery_only_look)))
        compose.onNodeWithText(str(S.string.gallery_only_look)).assertExists()
        compose.onNodeWithText(str(S.string.gallery_review_choose)).assertDoesNotExist()
    }

    @Test
    fun `memories keep their way to a backup`() {
        var backUp = 0
        val walked = GallerySamples.withKeeper.let { g ->
            g.copy(members = g.members.map { it.copy(item = GalleryFakes.walked(it.item)) })
        }
        assertTrue(walked.members.any { it.item.category == Category.MOVE })
        show(walked, GalleryActions(onBackUp = { backUp++ }))
        compose.onNodeWithTag(
            GALLERY_GROUP_TAG,
        ).performScrollToNode(androidx.compose.ui.test.hasTestTag("galleryBackUp"))
        compose.onNodeWithTag("galleryBackUp").performClick()
        compose.waitForIdle()
        assertEquals(1, backUp)
    }
}
