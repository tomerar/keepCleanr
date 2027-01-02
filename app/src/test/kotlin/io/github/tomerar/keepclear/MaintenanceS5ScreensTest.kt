// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import io.github.tomerar.keepclear.engine.scan.ScanItem
import io.github.tomerar.keepclear.engine.scan.inventory.Arrival
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewEntry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A made-up Downloads folder in every state the screens have to show (maintenance S5). */
internal object DownloadsPhone {
    const val NOW = OwnerPhone.NOW
    private const val DAY = 86_400_000L
    private const val FOLDER = "/storage/emulated/0/Download"

    private fun file(name: String, size: Long, daysAgo: Int) =
        "$FOLDER/$name".let { ScanItem(KPath.Local(it), it, size, NOW - daysAgo * DAY) }

    private fun seen(item: ScanItem, arrival: Arrival) = item.path to
        ReviewEntry(item.path, "walk:/storage/emulated/0", ContentVersion.of(item), arrival, NOW - 9 * DAY, NOW - DAY)

    private val fresh = listOf(
        file("maps-11.140.apk", 142_000_000, 2),
        file("game.xapk", 812_000_000, 3),
        file("photos-from-dana.zip", 356_000_000, 5),
        file("חשבונית ינואר.pdf", 240_000, 1),
        file("boarding-pass.pdf", 90_000, 1),
        file("voice-note.opus", 1_200_000, 4),
    )
    private val old = file("family-film.mkv", 2_400_000_000, 300)
    private val later = file("manual.pdf", 18_000_000, 8)
    val items = fresh + old + later
    val summary = ClassificationSummary.of(items.map { Classifier().classify(it, now = NOW) })
    private val ledger = (fresh.map { seen(it, Arrival.NEW) } + seen(old, Arrival.BASELINE) + seen(later, Arrival.NEW))
        .toMap() + seen(fresh[2], Arrival.CHANGED)
    private val decisions = mapOf(
        later.path to
            ReviewDecision(later.path, ContentVersion.of(later), ReviewDecision.Kind.LATER, NOW, NOW + 7 * DAY),
    )

    val full = DownloadsUi(DownloadsReview.of(summary, ledger, decisions, NOW))
    val nothingNew = DownloadsUi(DownloadsReview())
    val firstLook =
        DownloadsUi(full.review.without(items.mapTo(HashSet()) { it.path } - old.path), firstLook = true)
    val stale = DownloadsUi(DownloadsReview(), upToDate = false)

    /** Nothing is new, and there is more to see: what was there before and what was put off. */
    val quiet = DownloadsUi(full.review.without(fresh.mapTo(HashSet()) { it.path }))

    /** S11b: one file of every standing, with names in two languages and a long one. */
    val everyState: DownloadsUi = run {
        val due = file("receipt-scan.pdf", 900_000, 12)
        val kept = file("train-ticket.pdf", 310_000, 20)
        val unseen = file("just-arrived.docx", 64_000, 0)
        val own = file("keys-backup.zip", 7_000_000, 90)
        val long = file("סיכום פגישה - Q4 planning notes and budget (final version 3).pdf", 5_400_000, 6)
        val photo = file("IMG_2041.jpg", 3_800_000, 7)
        val all = items + listOf(due, kept, unseen, own, long, photo)

        fun decided(item: ScanItem, kind: ReviewDecision.Kind, dueAt: Long?) =
            item.path to ReviewDecision(item.path, ContentVersion.of(item), kind, NOW - 9 * DAY, dueAt)
        val classifier = Classifier(keptByUser = listOf(own.path))
        DownloadsUi(
            DownloadsReview.of(
                ClassificationSummary.of(all.map { classifier.classify(it, now = NOW) }),
                ledger + listOf(due, kept, own, long, photo).map { seen(it, Arrival.NEW) },
                decisions + decided(due, ReviewDecision.Kind.LATER, NOW - DAY) +
                    decided(kept, ReviewDecision.Kind.KEEP, null),
                NOW,
            ),
        )
    }

    fun state(ui: DownloadsUi?, allFiles: Boolean? = true) = HomeUiState(
        totalBytes = OwnerPhone.home.totalBytes,
        freeBytes = OwnerPhone.home.freeBytes,
        mediaAccess = MediaAccess.FULL,
        allFiles = allFiles,
        scan = ScanState.Done(items.size, items.sumOf { it.size }, complete = ui?.upToDate != false),
        summary = summary,
        downloads = ui,
        lastCheckedAt = NOW - DAY,
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS5ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(DownloadsPhone.state(DownloadsPhone.full))
    private val calls = mutableListOf<String>()
    private val actions = DownloadsActions(
        onKeep = { calls += "keep ${it.map { p -> p.substringAfterLast('/') }}" },
        onLater = { paths, due -> calls += "later ${paths.size} in ${(due - DownloadsPhone.NOW) / 86_400_000.0}" },
        onForget = { calls += "forget ${it.substringAfterLast('/')}" },
        onUndo = { calls += "undo ${it.before.size}" },
        onNoticeDone = { calls += "done" },
        onScanAgain = { calls += "scan" },
        onOpenSystemDownloads = { calls += "system" },
    )

    private fun show() = compose.setContent {
        KeepClearTheme(reducedMotion = true) {
            CompositionLocalProvider(LocalClock provides { DownloadsPhone.NOW }) {
                AppScreens(
                    state = state,
                    onOpen = { state = Nav.open(state, it) },
                    onBack = { state = Nav.back(state) },
                    home = {
                        HomeScreen(
                            state,
                            showDebugTools = false,
                            actions = HomeActions(onOpenDownloads = { state = Nav.open(state, Screen.Downloads) }),
                        )
                    },
                    selectionActions = SelectionActions(
                        onSelect = { key, paths -> state = state.copy(selections = state.selections + (key to paths)) },
                    ),
                    safeActions = SafeActions(
                        onClean = { items, confirmation ->
                            calls += "clean ${items.map { it.item.path.substringAfterLast('/') }} " +
                                "confirmed ${confirmation.paths.size}"
                        },
                    ),
                    downloadsActions = actions,
                )
            }
        }
    }

    private fun openList(ui: DownloadsUi = DownloadsPhone.full) {
        state = DownloadsPhone.state(ui).copy(screens = listOf(Screen.Home, Screen.Downloads))
    }

    private val selected: Set<String>
        get() {
            compose.waitForIdle()
            return state.selections[Downloads.key].orEmpty().map { it.substringAfterLast('/') }.toSet()
        }

    private fun item(tag: String) =
        compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag(tag)).let { compose.onNodeWithTag(tag) }

    /** The chips are at the top of the list, in lines that scroll sideways. */
    private fun chip(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag("downloads").performScrollToIndex(0)
        return compose.onNodeWithTag(tag).performScrollTo()
    }

    private fun names(): List<String> {
        val list = compose.onNodeWithTag("downloads")
        list.performScrollToIndex(0)
        return state.downloads!!.review.all.map { it.path.substringAfterLast('/') }.filter {
            runCatching { list.performScrollToNode(hasTestTag("download_$it")) }.isSuccess
        }
    }

    private fun total() = item("downloadsTotal")

    @Test
    fun `Home says what waits in one line, and it leads to the list where nothing is selected`() {
        show()
        compose.onNodeWithTag("openDownloads").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("downloadsLine", useUnmergedTree = true).assertTextContains("6 files", substring = true)
        compose.onNodeWithTag("openDownloads").performClick()
        compose.onNodeWithTag("view_NEW").assertIsSelected().assertTextEquals("New · ${Bidi.isolate("6")}")
        compose.onNodeWithTag("view_ALL").assertTextEquals("All · ${Bidi.isolate("8")}")
        compose.onNodeWithTag("view_LATER").assertTextEquals("Later · ${Bidi.isolate("1")}")
        // U2: what was there before is not among the new, nor in their total.
        total().assertTextContains("6 files", substring = true)
        assertEquals(setOf("family-film.mkv", "manual.pdf"), DownloadsPhone.items.map { it.name() }.toSet() - names())
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
    }

    private fun io.github.tomerar.keepclear.engine.scan.ScanItem.name() = path.substringAfterLast('/')

    @Test
    fun `every state has its own words, and a stale list can be scanned again from there`() {
        show()
        val line = compose.onNodeWithTag("downloadsLine", useUnmergedTree = true)
        for ((ui, text) in listOf(
            DownloadsPhone.nothingNew to "Nothing new since your last review.",
            DownloadsPhone.firstLook to
                "KeepClear now knows what is in Downloads. Files that arrive from now on will show here.",
            DownloadsPhone.stale to
                "This scan didn't finish or couldn't be saved, so new files may be missing here.",
        )) {
            state = DownloadsPhone.state(ui)
            compose.waitForIdle()
            line.assertTextEquals(text)
        }
        openList(DownloadsPhone.stale)
        compose.onNodeWithTag("downloadsStale").assertIsDisplayed()
        compose.onAllNodesWithTag("downloadsEmpty").assertCountEquals(0)
        compose.onNodeWithTag("downloadsScan").performClick()
        assertEquals(listOf("scan"), calls)
        // Before any scan there is no card that promises something.
        state = HomeUiState(mediaAccess = MediaAccess.NONE, lastCheckedAt = DownloadsPhone.NOW)
        compose.waitForIdle()
        compose.onAllNodesWithTag("openDownloads").assertCountEquals(0)
        compose.onNodeWithTag("lastChecked").assertExists()
    }

    @Test
    fun `without All files access the screen says what it can't see`() {
        for (access in listOf(false, null)) {
            if (access == false) show()
            state = DownloadsPhone.state(DownloadsPhone.nothingNew, allFiles = access)
                .copy(screens = listOf(Screen.Home, Screen.Downloads))
            compose.waitForIdle()
            compose.onNodeWithTag("downloadsMediaOnly").assertIsDisplayed()
            // S9: and where the rest can be seen.
            calls.clear()
            compose.onNodeWithTag("downloadsOpenSystem").performClick()
            assertEquals(listOf("system"), calls)
        }
        state = state.copy(allFiles = true)
        compose.waitForIdle()
        compose.onAllNodesWithTag("downloadsMediaOnly").assertCountEquals(0)
        compose.onAllNodesWithTag("downloadsOpenSystem").assertCountEquals(0)
    }

    @Test
    fun `the decisions are for what is selected, and the sheet says the day before it is saved`() {
        openList()
        show()
        chip("type_INSTALLERS").performClick()
        item("selectAll").performClick()
        compose.onNodeWithTag("keepVersion").performClick()
        compose.onNodeWithTag("remindLater").performClick()
        compose.onNodeWithText("There is no notification.", substring = true).assertExists()
        val due = LaterChoice.WEEK.dueAt(DownloadsPhone.NOW, java.time.ZoneId.systemDefault())
        val day = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH)
            .format(java.time.Instant.ofEpochMilli(due).atZone(java.time.ZoneId.systemDefault()))
        compose.onNodeWithTag("later_WEEK").assertTextContains(day, substring = true).performClick()
        assertEquals("keep [maps-11.140.apk, game.xapk]", calls[0])
        assertEquals("later 2 in ${(due - DownloadsPhone.NOW) / 86_400_000.0}", calls[1])
        compose.onAllNodesWithTag("laterSheet").assertCountEquals(0)
    }

    @Test
    fun `the review lane's own groups have no download decisions`() {
        state = state.copy(screens = listOf(Screen.Home, Screen.Group("apk_files", Category.REVIEW)))
        show()
        compose.onNodeWithTag("selectAll").performClick()
        compose.onNodeWithTag("deleteSelected").assertExists()
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
    }

    @Test
    fun `U4 one file says when it was seen, what the trash means, and can be decided`() {
        openList()
        show()
        item("download_photos-from-dana.zip").performClick()
        val preview = compose.onNodeWithTag("preview")
        preview.performScrollToNode(hasTestTag("downloadsSeen"))
        compose.onNodeWithTag("downloadsSeen").assertTextContains("Changed since it was last seen", substring = true)
        preview.performScrollToNode(hasTestTag("keepVersion"))
        compose.onNodeWithText("The space comes back only when the trash is emptied.", substring = true).assertExists()
        // Nothing on this screen opens, installs or unpacks the file (S11-UX).
        for (word in listOf("Open", "Install", "Extract")) {
            compose.onAllNodesWithText(word, substring = false).assertCountEquals(0)
        }
        compose.onNodeWithTag("keepVersion").performClick()
        assertEquals(listOf("keep [photos-from-dana.zip]"), calls)
        assertEquals(Screen.Downloads, state.screens.last())
    }

    @Test
    fun `S11b a tap shows a file, only the box selects it, and the file's screen selects just that one`() {
        openList()
        show()
        item("select_maps-11.140.apk").assertIsOff().performClick()
        assertEquals(setOf("maps-11.140.apk"), selected)
        item("select_maps-11.140.apk").assertIsOn()
        item("download_game.xapk").performClick()
        assertEquals(setOf("maps-11.140.apk"), selected)
        compose.onNodeWithTag("preview").performScrollToNode(hasTestTag("selectInList"))
        compose.onNodeWithTag("selectInList").performClick()
        assertEquals(Screen.Downloads, state.screens.last())
        assertEquals(setOf("maps-11.140.apk", "game.xapk"), selected)
        compose.onNodeWithTag("selectionCount", useUnmergedTree = true).assertTextContains("2 files", substring = true)
    }

    @Test
    fun `S11b a filter, a search and another view take what they hide out of the selection, and never add`() {
        openList()
        show()
        item("selectAll").performClick()
        assertEquals(6, selected.size)
        chip("type_DOCUMENTS").performClick()
        assertEquals(setOf("חשבונית ינואר.pdf", "boarding-pass.pdf"), selected)
        item("downloadsUnselected").assertTextContains("4 files", substring = true)
        item("downloadsSearch").performTextInput("PASS board")
        assertEquals(setOf("boarding-pass.pdf"), selected)
        // Taking the filter and the search off again selects nothing more.
        chip("type_DOCUMENTS").performClick()
        item("downloadsSearch").performTextClearance()
        compose.waitForIdle()
        assertEquals(6, names().size)
        assertEquals(setOf("boarding-pass.pdf"), selected)
        chip("view_ALL").performClick().assertIsSelected()
        assertEquals(setOf("boarding-pass.pdf"), selected)
        chip("view_LATER").performClick().assertIsSelected()
        assertEquals(emptySet<String>(), selected)
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
    }

    @Test
    fun `S11b a selection from elsewhere that isn't on the screen is never acted on`() {
        openList()
        val hidden = DownloadsPhone.items.first { it.path.endsWith("family-film.mkv") }.path
        state = state.copy(selections = mapOf(Downloads.key to setOf(hidden, "/gone")))
        show()
        compose.waitForIdle()
        assertEquals(emptySet<String>(), selected)
        compose.onAllNodesWithTag("deleteSelected").assertCountEquals(0)
    }

    @Test
    fun `S11b the same confirmation as everywhere, with exactly what was selected`() {
        openList()
        show()
        item("select_maps-11.140.apk").performClick()
        item("select_game.xapk").performClick()
        compose.onNodeWithTag("deleteSelected").performClick()
        assertEquals("nothing happens before the confirmation", emptyList<String>(), calls)
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("confirmDelete") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("confirmDelete").performClick()
        assertEquals(listOf("clean [maps-11.140.apk, game.xapk] confirmed 2"), calls)
        assertEquals(emptySet<String>(), selected)
    }

    @Test
    fun `S11b every file says in words where it stands, and only candidates can be selected`() {
        openList(DownloadsPhone.everyState)
        show()
        chip("view_ALL").performClick()
        for ((name, words) in mapOf(
            "maps-11.140.apk" to "New",
            "photos-from-dana.zip" to "Changed",
            "receipt-scan.pdf" to "You asked to be reminded",
            "manual.pdf" to "Comes back on",
            "train-ticket.pdf" to "You keep this version",
            "keys-backup.zip" to "Protected",
        )) {
            item("download_$name").assertTextContains(words, substring = true)
        }
        for (name in listOf("family-film.mkv", "just-arrived.docx")) {
            compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag("download_$name"))
            compose.onAllNodes(hasTestTag("downloadState") and hasAnyAncestor(hasTestTag("download_$name")), true)
                .assertCountEquals(0)
        }
        item("download_keys-backup.zip")
        compose.onAllNodesWithTag("select_keys-backup.zip").assertCountEquals(0)
        // A file no finished scan has on record can be chosen, and there is no decision about it yet.
        item("select_just-arrived.docx").performClick()
        compose.onNodeWithTag("deleteSelected").assertExists()
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
        compose.onNodeWithTag("selectionClear").performClick()
        item("download_just-arrived.docx").performClick()
        compose.onNodeWithTag("preview").performScrollToNode(hasTestTag("downloadsSeen"))
        compose.onNodeWithTag("downloadsSeen").assertTextContains("hasn't finished a scan", substring = true)
        compose.onAllNodesWithTag("keepVersion").assertCountEquals(0)
    }

    @Test
    fun `S11b a decision of an earlier day can be taken back on the file's screen`() {
        openList(DownloadsPhone.everyState)
        show()
        chip("view_ALL").performClick()
        for ((name, button) in listOf(
            "train-ticket.pdf" to "Ask about it again",
            "manual.pdf" to "Remove the reminder",
        )) {
            item("download_$name").performClick()
            compose.onNodeWithTag("preview").performScrollToNode(hasTestTag("forgetDecision"))
            compose.onNodeWithTag("forgetDecision").assertTextEquals(button).performClick()
            assertEquals(Screen.Downloads, state.screens.last())
        }
        assertEquals(listOf("forget train-ticket.pdf", "forget manual.pdf"), calls)
    }

    @Test
    fun `S11b an empty list leads on to what there is, largest first`() {
        openList(DownloadsPhone.quiet)
        show()
        item("downloadsEmpty").assertTextEquals("No new downloads in the folders checked.")
        item("downloadsShowLarge").performClick()
        compose.onAllNodesWithTag("downloadsSort").assertCountEquals(0)
        chip("view_ALL").assertIsSelected()
        chip("largeOnly").assertIsSelected()
        assertEquals(listOf("family-film.mkv"), names())
        item("downloadsSearch").performTextInput("nothing like this")
        item("downloadsNoMatch").assertExists()
        item("downloadsClearFilter").performClick()
        chip("view_ALL").assertIsSelected()
        assertEquals(setOf("family-film.mkv", "manual.pdf"), names().toSet())
    }

    @Test
    fun `S11b going back from a file finds the list as it was left`() {
        openList(DownloadsPhone.everyState)
        show()
        chip("view_ALL").performClick()
        compose.onNodeWithTag("downloads").performScrollToNode(hasTestTag("downloadsSort"))
        compose.onNodeWithTag("downloadsSort").assertTextContains("Newest first").performClick()
        compose.onNodeWithTag("sort_LARGEST").performClick()
        chip("type_DOCUMENTS").performClick()
        item("download_train-ticket.pdf").performClick()
        compose.onNodeWithTag("preview").assertIsDisplayed()
        state = Nav.back(state)
        compose.waitForIdle()
        compose.onNodeWithTag("download_train-ticket.pdf").assertIsDisplayed()
        chip("type_DOCUMENTS").assertIsSelected()
        item("downloadsSort").assertTextContains("Largest first")
        chip("view_ALL").assertIsSelected()
    }

    @Test
    fun `S11b back takes the selection off first, and then leaves`() {
        openList()
        show()
        item("selectAll").performClick()
        compose.waitForIdle()
        assertEquals(6, selected.size)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(emptySet<String>(), selected)
        assertEquals(Screen.Downloads, state.screens.last())
    }

    @Test
    fun `the notice undoes a decision, and a failed save has nothing to undo`() {
        state =
            state.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.KEPT, mapOf("/a" to null, "/b" to null)))
        show()
        compose.onNodeWithText("stay as they are now", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("downloadsNoticeUndo").assertTextEquals("Undo").performClick()
        state = state.copy(downloadsNotice = DownloadsNotice(DownloadsNotice.Kind.NOT_SAVED))
        compose.waitForIdle()
        compose.onNodeWithTag("downloadsNoticeUndo").assertTextEquals("Close").performClick()
        assertEquals(listOf("undo 2", "done"), calls)
    }
}
