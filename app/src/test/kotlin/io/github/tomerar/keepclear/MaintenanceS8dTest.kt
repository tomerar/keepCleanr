// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.tomerar.keepclear.MaintenancePhone.Companion.MEDIA
import io.github.tomerar.keepclear.MaintenancePhone.Companion.OLD
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.MaintenancePhone.Companion.lines
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.ClassifiedItem
import io.github.tomerar.keepclear.engine.classify.FileGroups
import io.github.tomerar.keepclear.engine.classify.FileType
import io.github.tomerar.keepclear.engine.classify.GroupRule
import io.github.tomerar.keepclear.engine.classify.SuggestionKind
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.scan.Source
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Maintenance S8d, in both flavors: the gallery comparison over what the inventory gives it. The phone gives photos
 * only, so both flavors find them through MediaStore, which is what the comparison can open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS8dTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone
    private val fakes = GalleryFakes()

    private val beach = "$ROOT/DCIM/Camera/beach.jpg"
    private val beachAgain = "$ROOT/DCIM/Camera/beach2.jpg"
    private val saved = "$ROOT/Download/beach.jpg"
    private val savedCopy = "$ROOT/Download/beach (1).jpg"
    private val other = "$ROOT/Download/receipt.jpg"
    private val all = listOf(beach, beachAgain, saved, savedCopy, other)

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        if (p.walks) p.allFiles(false)
        p.app.galleryFactory = { fakes.coordinator() }
        p.add(beach, 9_000_000, mime = "image/jpeg")
        p.add(beachAgain, 8_000_000, mime = "image/jpeg")
        p.add(saved, 3_000_000, mime = "image/jpeg")
        p.add(savedCopy, 3_000_000, OLD + 60_000, mime = "image/jpeg")
        p.add(other, 1_000_000, mime = "image/jpeg")
        for (path in all - other) fakes.family[path] = 0
    }

    @After
    fun tearDown() = p.close()

    private fun scanned(): HomeViewModel = p.home().also {
        it.refresh()
        p.awaitShown(it)
    }

    private fun GalleryViewModel.compared(home: HomeViewModel): GalleryUi {
        controller.start(home.state.value.summary, scanComplete = true)
        TestApp.settle(20)
        TestApp.awaitMain("compared") { state.value.phase == GalleryPhase.DONE }
        return state.value
    }

    private fun gallery() = p.viewModel(GalleryViewModel::class.java)

    private fun GalleryUi.shown() = groups.flatMap { g -> g.members.map { it.item.item.path } }

    private fun ClassificationSummary.items() = groups.flatMap { it.items }

    @Test
    fun `a photo in several views is counted once, and a comparison changes no count`() {
        val home = scanned()
        val summary = home.state.value.summary!!

        fun counts() = listOf(
            Category.entries.map { summary.total(it) },
            home.state.value.suggestions(OLD),
            FileGroups.together(
                FileGroups.of(
                    listOf(
                        GroupRule("a", "Photos", types = setOf(FileType.PHOTOS)),
                        GroupRule("b", "Large", minBytes = 2_000_000),
                    ),
                    summary,
                    emptyMap(),
                    OLD,
                ),
            ),
        )
        val before = counts()
        assertEquals(24_000_000L, summary.items().sumOf { it.item.size })
        val together = before.last()
        assertEquals("in two groups, once in the total", Total(5, 24_000_000), together)

        val ui = gallery().compared(home)
        assertEquals("four alike, each once", (all - other).sorted(), ui.shown().sorted())
        assertSame("the lists still show the scan's own result", summary, home.state.value.summary)
        assertEquals(before, counts())
        assertTrue("nothing is chosen", home.state.value.selections.values.all { it.isEmpty() })
        assertEquals(Category.MOVE, ui.groups.single().members.first { it.item.item.path == beach }.item.category)
    }

    @Test
    fun `no photo is both an exact copy and open to the comparison, and the copy that stays isn't counted`() {
        if (p.walks) p.allFiles(true)
        val sent = "$ROOT/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG-1.jpg"
        p.add(sent, 9_000_000, mime = "image/jpeg", content = beach.hashCode().toLong())
        val home = scanned()
        val summary = home.state.value.summary!!
        val copies = home.state.value.copyGroups
        // Exact copies are looked for among files read by path; the comparison opens MediaStore's photos.
        assertEquals(if (p.walks) listOf(setOf(sent, beach)) else emptyList(), copies)
        assertEquals(!p.walks, summary.hasPhotosToCompare())
        if (!p.walks) return
        assertEquals(Category.SAFE, summary.items().single { it.item.path == sent }.category)
        assertEquals(Category.MOVE, summary.items().single { it.item.path == beach }.category)
        val clean = home.state.value.suggestions(OLD)!!.list.single { it.kind == SuggestionKind.CLEAN }
        assertEquals(Total(1, 9_000_000) to 9_000_000L, clean.files to clean.upTo)
    }

    @Test
    fun `after an unchanged scan from the saved list the comparison reads no photo again`() {
        val home = scanned()
        val gallery = gallery()
        assertEquals(5, gallery.compared(home).details.newlyDecoded)
        val first = home.state.value.summary!!.lines()
        p.scan(home)
        assertEquals(first, home.state.value.summary!!.lines())
        assertTrue(home.state.value.summary!!.items().all { it.item.ref is KPath.Media })
        val again = gallery.compared(home)
        assertEquals(0 to 5, again.details.newlyDecoded to again.details.fromCache)
        assertEquals(5, fakes.decoded.get())
    }

    @Test
    fun `a photo marked as a favourite, replaced or gone since leaves the comparison after the next scan`() {
        val home = scanned()
        val gallery = gallery()
        gallery.compared(home)
        p.media.truth().single { it.path == beach }.let { row -> p.media.update(row.id) { it.copy(isFavorite = true) } }
        p.replace(beachAgain, 8_100_000, OLD + 1)
        p.scan(home)
        gallery.controller.refresh(home.state.value.summary)
        TestApp.awaitMain("two are left") { gallery.state.value.shown().sorted() == listOf(savedCopy, saved).sorted() }
        val favourite = home.state.value.summary!!.items().single { it.item.path == beach }
        assertTrue(favourite.item.isFavorite)
        assertFalse("never offered for cleaning", favourite.category == Category.SAFE)

        p.remove(savedCopy)
        p.scan(home)
        gallery.controller.refresh(home.state.value.summary)
        TestApp.awaitMain("one alone is no group") { gallery.state.value.groups.isEmpty() }
    }

    @Test
    fun `a link leads to the comparison only when it could open two photos`() {
        val home = scanned()
        val summary = home.state.value.summary!!
        assertTrue(summary.hasPhotosToCompare())

        fun with(change: (ClassifiedItem) -> ClassifiedItem) =
            ClassificationSummary.of(summary.items().map(change))
        assertFalse(
            "found by walking folders",
            with { it.copy(item = it.item.copy(ref = KPath.Local(it.item.path), source = Source.FILE_WALK)) }
                .hasPhotosToCompare(),
        )
        assertFalse(
            "favourites stay out",
            with {
                it.copy(item = it.item.copy(isFavorite = true))
            }.hasPhotosToCompare(),
        )
        assertFalse("one photo", ClassificationSummary.of(summary.items().take(1)).hasPhotosToCompare())
    }

    @Test
    fun `T05 when access is taken back no group of the comparison stays on screen`() {
        val home = scanned()
        val gallery = gallery()
        assertEquals(4, gallery.compared(home).shown().size)
        p.deny(*MEDIA)
        home.refresh()
        TestApp.awaitMain("nothing is shown") { home.state.value.summary == null }
        gallery.controller.refresh(home.state.value.summary)
        TestApp.awaitMain("no photo is named") { gallery.state.value.groups.isEmpty() }
    }
}

/** S8d: the link on the free-space screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS8dScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val photos = ClassificationSummary.of((1..3).map { GalleryFakes.photo(it) })
    private var state by mutableStateOf(SpacePhone.short.copy(summary = photos))

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            AppScreens(
                state = state,
                onOpen = { state = Nav.open(state, it) },
                onBack = { state = Nav.back(state) },
                home = {},
            )
        }
    }

    @Test
    fun `the link opens the comparison, chooses nothing and promises no size`() {
        show()
        compose.onNodeWithTag("space").performScrollToNode(hasTestTag(GALLERY_ENTRY_TAG))
        compose.onNodeWithTag(GALLERY_ENTRY_TAG).performClick()
        assertEquals(Screen.Gallery, state.screens.last())
        assertTrue(state.selections.isEmpty())
    }

    @Test
    @Config(qualifiers = "w411dp-h4000dp") // tall enough for the whole list, so "not there" means just that
    fun `no link without two photos to compare, before a scan, or with enough space`() {
        state = SpacePhone.short.copy(summary = ClassificationSummary.of(listOf(GalleryFakes.photo(1))))
        show()
        compose.onNodeWithTag(GALLERY_ENTRY_TAG).assertDoesNotExist()
        state = SpacePhone.short.copy(summary = null)
        compose.onNodeWithTag("suggestAfterScan").assertExists()
        compose.onNodeWithTag(GALLERY_ENTRY_TAG).assertDoesNotExist()
        state = SpacePhone.near.copy(summary = photos)
        compose.onNodeWithTag(GALLERY_ENTRY_TAG).assertDoesNotExist()
    }
}
