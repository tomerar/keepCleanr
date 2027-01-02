// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.Total
import io.github.tomerar.keepclear.engine.enrich.CopyGroup
import io.github.tomerar.keepclear.engine.enrich.CopySearch
import io.github.tomerar.keepclear.engine.enrich.Evidence
import io.github.tomerar.keepclear.engine.enrich.ExactCopy
import io.github.tomerar.keepclear.engine.enrich.ExactCopySearch
import io.github.tomerar.keepclear.engine.scan.ScanItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Made-up copies of every kind the "Exact copies" screen has to show. */
internal object CopiesPhone {
    private const val ROOT = "/storage/emulated/0"
    private const val DAY = 86_400_000L

    private fun file(path: String, size: Long, daysAgo: Int, favourite: Boolean = false) = Classifier().classify(
        ScanItem(
            KPath.Local("$ROOT/$path"),
            "$ROOT/$path",
            size,
            OwnerPhone.NOW - daysAgo * DAY,
            isFavorite = favourite,
        ),
        now = OwnerPhone.NOW,
    )

    private fun group(hash: String, vararg files: io.github.tomerar.keepclear.engine.classify.ClassifiedItem) =
        CopyGroup(hash, files[0].item.size, files.map { ExactCopy(it, ExactCopySearch.staysBecause(it)) })

    val film = group(
        "aaaaaaaa",
        file("Movies/family-film-2025.mkv", 1_400_000_000, 320),
        file("Download/family-film-2025 (1).mkv", 1_400_000_000, 41),
        file("Documents/סרטים/סרט משפחתי סופי.mkv", 1_400_000_000, 40),
    )
    val photo = group(
        "bbbbbbbb",
        file("DCIM/Camera/IMG_20260714_181203.jpg", 4_800_000, 110),
        file("Download/IMG_20260714_181203.jpg", 4_800_000, 90),
    )
    val report = group(
        "cccccccc",
        file("Documents/Tax/annual-report-2025.pdf", 2_300_000, 200, favourite = true),
        file("Download/annual-report-2025.pdf", 2_300_000, 201),
    )
    val album = group(
        "dddddddd",
        file("DCIM/Camera/IMG_20260801_090000.jpg", 3_900_000, 92),
        file("Pictures/Trip/IMG_20260801_090000.jpg", 3_900_000, 91),
    )
    private val all = listOf(film, photo, report, album)

    private fun items(groups: List<CopyGroup>) = groups.flatMap { g -> g.copies.map { it.item } }

    val summary = ClassificationSummary.of(items(all))
    val total = Total(64, 5_100_000_000)
    val ready = CopiesUi(toCompare = total)
    val nothing = CopiesUi(toCompare = Total())
    val running = CopiesUi(
        CopiesPhase.RUNNING,
        total,
        CopySearch(total, checked = 12, checkedBytes = 4_300_000_000, groups = listOf(film)),
        listOf(film),
    )
    val stopped = running.copy(phase = CopiesPhase.STOPPED)
    val waits = stopped.copy(waits = true)
    val done = CopiesUi(
        CopiesPhase.DONE,
        total,
        CopySearch(total, checked = 64, checkedBytes = total.bytes, groups = all, skipped = 2, finished = true),
        all,
    )
    val onlyMemories = done.copy(groups = listOf(album))
    val none = done.copy(groups = emptyList(), search = done.search?.copy(groups = emptyList(), skipped = 0))

    fun state() = OwnerPhone.home.copy(
        summary = summary,
        allFiles = true,
        screens = listOf(Screen.Home, Screen.CategoryList(Category.REVIEW), Screen.Copies),
    )
}

/** S10c: the "Exact copies" screen: what it says, what can be chosen in it, and what it hands over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp")
class MaintenanceS10cScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var ui by mutableStateOf(CopiesPhone.done)
    private var state by mutableStateOf(CopiesPhone.state())
    private val removed = mutableListOf<Pair<Set<String>, Map<String, Evidence>>>()
    private val asked = mutableListOf<String>()
    private val opened = mutableListOf<Screen>()

    private fun show(first: CopiesUi = CopiesPhone.done) {
        ui = first
        compose.setContent {
            KeepClearTheme(reducedMotion = true) {
                CompositionLocalProvider(
                    LocalThumbnailLoader provides OwnerPhone.thumbnails,
                    LocalClock provides { OwnerPhone.NOW },
                ) {
                    AppScreens(
                        state = state,
                        onOpen = { opened += it },
                        onBack = { opened += Screen.Home },
                        home = {},
                        copies = CopiesHost(
                            value = ui,
                            actions = CopiesActions(
                                onOpen = { asked += "open" },
                                onStart = { asked += "start" },
                                onStop = { asked += "stop" },
                                onRemove = { items, confirmation, evidence ->
                                    assertEquals(items.map { it.item.path }.toSet(), confirmation.paths)
                                    removed += confirmation.paths to evidence
                                },
                            ),
                        ),
                    )
                }
            }
        }
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("copies").performScrollToNode(hasTestTag(tag))

    private fun box(name: String) = scrollTo("select_$name").let { compose.onNodeWithTag("select_$name") }

    private val film = CopiesPhone.film.copies.map { it.path.substringAfterLast('/') }

    @Test
    fun `it is one tap from the review list, and it reads nothing by itself`() {
        state = CopiesPhone.state().let { it.copy(screens = it.screens.dropLast(1)) }
        show(CopiesPhone.ready)
        compose.onNodeWithTag("copiesEntry").assertHasClickAction().performClick()
        assertEquals(listOf<Screen>(Screen.Copies), opened)
        assertEquals(emptyList<String>(), asked)
        state = CopiesPhone.state()
        compose.waitForIdle()
        assertEquals(listOf("open"), asked)
        compose.onNodeWithTag("copiesToCompare").assertIsDisplayed()
        compose.onNodeWithTag("copiesStart").performClick()
        assertEquals(listOf("open", "start"), asked)
    }

    @Test
    fun `nothing is selected, and the last copy of a group can't be`() {
        show()
        for (name in film) box(name).assertIsOff().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
        box(film[0]).performClick()
        box(film[2]).performClick()
        box(film[1]).assertIsOff().assertIsNotEnabled()
        compose.onNodeWithTag("deleteSelected").assertTextContains("2.8", substring = true)
        // Another one can stay instead.
        box(film[0]).assertIsOn().performClick()
        box(film[1]).assertIsEnabled().performClick()
        box(film[0]).assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun `memories and favourites say why they stay and have no box`() {
        show()
        scrollTo("copyGroup_bbbbbbbb")
        compose.onNodeWithText("A memory, so it stays").assertIsDisplayed()
        // The same name twice: only the one in Downloads can be chosen.
        compose.onAllNodesWithTag("select_IMG_20260714_181203.jpg").assertCountEquals(1)
        scrollTo("copyGroup_dddddddd")
        compose.onAllNodesWithTag("select_IMG_20260801_090000.jpg").assertCountEquals(0)
        scrollTo("copyGroup_cccccccc")
        compose.onNodeWithText("A favourite, so it stays").assertIsDisplayed()
    }

    @Test
    fun `the confirmation is the only way on, and it takes what each copy relies on with it`() {
        show()
        box(film[1]).performClick()
        box(film[2]).performClick()
        compose.onNodeWithTag("deleteSelected").performClick()
        compose.onNodeWithText("reads each file", substring = true).assertExists()
        assertTrue(removed.isEmpty())
        compose.onNodeWithTag("remove_${film[2]}").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("confirmDelete").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasTestTag("confirmDelete").and(isEnabled())).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("confirmDelete").performClick()
        compose.waitForIdle()
        val (paths, evidence) = removed.single()
        assertEquals(setOf(CopiesPhone.film.copies[1].path), paths)
        val proof = evidence.values.single()
        assertEquals(CopiesPhone.film.sha256, proof.sha256)
        assertEquals(listOf(CopiesPhone.film.copies[0].path), proof.witnesses.map { it.path })
        // And nothing is left selected.
        box(film[1]).assertIsOff()
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
    }

    @Test
    fun `the confirmation follows a scan that ends under it (E-CP-10)`() {
        show()
        box(film[1]).performClick()
        box(film[2]).performClick()
        compose.onNodeWithTag("deleteSelected").performClick()
        compose.onAllNodesWithTag("confirmRow").assertCountEquals(2)
        // One of the two is gone: the sheet is about the other one, and it still has its proof.
        val two = CopiesPhone.film.copy(copies = CopiesPhone.film.copies.dropLast(1))
        ui = CopiesPhone.done.copy(groups = listOf(two))
        compose.waitForIdle()
        compose.onAllNodesWithTag("confirmRow").assertCountEquals(1)
        // The copy that should stay is gone too: nothing can go, and the screen says why the sheet closed.
        ui = CopiesPhone.done.copy(groups = emptyList())
        compose.waitForIdle()
        compose.onAllNodesWithTag("reviewConfirm").assertCountEquals(0)
        compose.onNodeWithTag("copiesChanged").assertExists()
        // It doesn't come back by itself with the next scan.
        ui = CopiesPhone.done
        compose.waitForIdle()
        compose.onAllNodesWithTag("reviewConfirm").assertCountEquals(0)
        box(film[1]).assertIsOff().performClick()
        compose.onAllNodesWithTag("copiesChanged").assertCountEquals(0)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `leaving the screen ends the comparison, turning the phone doesn't (E-CP-7)`() {
        show(CopiesPhone.running)
        compose.waitForIdle()
        assertEquals(listOf("open"), asked)
        // A file's own page, another tab, Back: the screen is no longer there.
        state = state.copy(screens = state.screens + Screen.Trash)
        compose.waitForIdle()
        assertEquals(listOf("open", "stop"), asked)
        state = CopiesPhone.state()
        compose.waitForIdle()
        asked.clear()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertFalse("stop" in asked)
    }

    @Test
    fun `while files are read nothing can be chosen, and what left the list leaves the selection`() {
        show(CopiesPhone.running)
        scrollTo("copyGroup_aaaaaaaa")
        for (name in film) compose.onAllNodesWithTag("select_$name").assertCountEquals(0)
        scrollTo("copiesStop")
        compose.onNodeWithTag("copiesStop").performClick()
        assertEquals(listOf("open", "stop"), asked)
        ui = CopiesPhone.stopped
        box(film[1]).performClick()
        box(film[2]).performClick()
        // The one that wasn't chosen is gone since: the two that are left can't both go.
        val two = CopiesPhone.film.copy(copies = CopiesPhone.film.copies.drop(1))
        ui = CopiesPhone.stopped.copy(groups = listOf(two))
        compose.waitForIdle()
        for (name in film.drop(1)) box(name).assertIsOff()
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
    }

    @Test
    fun `it says what it can't know - a stop, a pause, skipped files, partial access, and only memories`() {
        show(CopiesPhone.stopped)
        compose.onNodeWithTag("copiesResult").assertTextContains("there may be more", substring = true)
        ui = CopiesPhone.waits
        compose.onNodeWithTag("copiesResult").assertTextContains("Paused", substring = true)
        ui = CopiesPhone.done
        compose.onNodeWithTag("copiesSkipped").assertTextContains("couldn't be compared", substring = true)
        compose.onAllNodesWithTag("copiesScope").assertCountEquals(0)
        state = state.copy(allFiles = false, mediaAccess = MediaAccess.PARTIAL)
        compose.onNodeWithTag("copiesScope").assertTextContains("you chose", substring = true)
        state = state.copy(mediaAccess = MediaAccess.FULL)
        compose.onNodeWithTag("copiesScope").assertTextContains("can see", substring = true)
        ui = CopiesPhone.onlyMemories
        compose.onAllNodesWithTag("copiesExtra").assertCountEquals(0)
        compose.onNodeWithTag("copiesBackUp").performClick()
        assertEquals(listOf<Screen>(Screen.Backup), opened)
        ui = CopiesPhone.nothing
        compose.onNodeWithTag("copiesResult").assertTextContains("No two files", substring = true)
        compose.onAllNodesWithTag("copiesStart").assertCountEquals(0)
    }
}
