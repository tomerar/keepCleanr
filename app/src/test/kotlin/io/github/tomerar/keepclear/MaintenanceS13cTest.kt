// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.backup.smb.SmbLocation
import io.github.tomerar.keepclear.backup.smb.SmbTargets
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme
import io.github.tomerar.keepclear.core.i18n.R
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.PauseReason
import io.github.tomerar.keepclear.engine.move.Receipt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

private const val PLACE = "smb://my-pc/Photos"

private fun networkJob(reason: PauseReason, free: Long? = null, network: Boolean = true) = JobView(
    MoveJob("j1", "t1", "my-pc", "KeepClear/Phone", OwnerPhone.NOW, JobState.PAUSED, reason, targetRef = PLACE),
    Receipt("j1", "my-pc", "KeepClear/Phone", 10, 10_000, emptyMap(), 0, 5, 0),
    canReadBack = true,
    totalBytes = 31_000_000_000,
    doneBytes = 12_900_000_000,
    targetFreeBytes = free,
    remainingBytes = 18_100_000_000,
    network = network,
)

/** S13c: backing up to a computer at home: setting it up, what a pause says, and Google Photos next to it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaintenanceS13cTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var connected: SmbLocation? = null

    private fun form(saved: SmbLocation? = null) = compose.setContent {
        KeepClearTheme {
            NetworkDriveDialog(saved, { connected = it }, {}, testAccountNotice = false, asDialog = false)
        }
    }

    private fun type(tag: String, text: String) {
        compose.onNodeWithTag(tag).performTextClearance()
        compose.onNodeWithTag(tag).performTextInput(text)
    }

    @Test
    fun `the form asks for what everybody needs, the rest waits behind More settings`() {
        form()
        for (tag in listOf("networkHost", "networkShare", "networkUser", "networkPassword")) {
            compose.onNodeWithTag(tag).assertExists()
        }
        for (tag in listOf("networkPort", "networkFolder", "networkDomain")) {
            compose.onNodeWithTag(tag).assertDoesNotExist()
        }
        compose.onNodeWithTag("networkMore").performClick()
        for (tag in listOf("networkPort", "networkFolder", "networkDomain")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("networkMore").assertDoesNotExist()
    }

    @Test
    fun `what was saved there is never hidden`() {
        form(SmbLocation("nas", "photos", folder = "Phone", user = "me", password = "pw"))
        compose.onNodeWithTag("networkFolder").assertTextContains("Phone")
        compose.onNodeWithTag("networkMore").assertDoesNotExist()
    }

    @Test
    fun `a pasted address fills the fields when the next one is tapped`() {
        form()
        type("networkHost", "\\\\my-pc\\Photos\\Phone")
        compose.onNodeWithTag("networkUser").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("networkHost").assertTextContains("my-pc")
        compose.onNodeWithTag("networkShare").assertTextContains("Photos")
        compose.onNodeWithTag("networkFolder").assertTextContains("Phone")
        type("networkUser", "me")
        type("networkPassword", "pw")
        compose.onNodeWithTag("networkConnect").performClick()
        assertEquals(SmbLocation("my-pc", "Photos", folder = "Phone", user = "me", password = "pw"), connected)
    }

    @Test
    fun `a pasted address is enough to connect at once, and only to that computer`() {
        form()
        type("networkHost", "smb://192.168.1.20:4455/My%20Photos")
        compose.onNodeWithTag("networkConnect").assertIsEnabled().performClick()
        assertEquals(SmbLocation("192.168.1.20", "My Photos", port = 4455), connected)
    }

    @Test
    fun `this phone's own address is refused inside a pasted one too (D3)`() {
        form()
        type("networkHost", "\\\\127.0.0.1\\Photos")
        compose.onNodeWithTag("networkConnect").assertIsNotEnabled()
        type("networkHost", "\\\\my-pc\\Photos\\..\\up")
        compose.onNodeWithTag("networkConnect").assertIsNotEnabled()
        assertNull(connected)
    }

    private fun paused(job: JobView, actions: MoveActions = MoveActions()) = compose.setContent {
        KeepClearTheme {
            MoveScreen(OwnerPhone.summary, MoveUiState(jobs = listOf(job)), OwnerPhone.NOW, false, actions, null)
        }
    }

    private fun pauseSays(vararg parts: String) =
        parts.forEach { compose.onNodeWithTag("pauseText").assert(hasText(it, substring = true)) }

    @Test
    fun `a computer that can't be reached is named, with what to check`() {
        paused(networkJob(PauseReason.TARGET_DISCONNECTED))
        pauseSays("can't reach", "my-pc")
        compose.onNodeWithTag("pauseNext").assert(hasText("Wi-Fi", substring = true))
        compose.onNodeWithTag("resume").assertExists()
    }

    @Test
    fun `a full computer says how much is missing, without a USB drive`() {
        paused(networkJob(PauseReason.TARGET_FULL, free = 2_300_000_000))
        pauseSays("my-pc", "18.1", "2.3")
        compose.onNodeWithTag("pauseNext").assert(hasText("Make room there", substring = true))
    }

    @Test
    fun `no pause of a network backup speaks of a USB drive or of plugging in, in both languages`() {
        val words = listOf("USB", "plug", "drive", "דיסק און קי", "לחבר אותו", "הכונן", "כונן")
        for (lang in listOf("en", "iw")) {
            val res = context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration)
                    .apply { setLocale(java.util.Locale.forLanguageTag(lang)) },
            )
            val next = PauseReason.entries.mapNotNull { pauseNextStep(it, network = true) }.map { res.getString(it) }
            val own = listOf(
                R.string.pause_unreachable,
                R.string.pause_access_network,
                R.string.pause_wrong_network,
                R.string.pause_full_network_sizes,
                R.string.pause_full_network_needed,
            ).map { res.getString(it) }
            for (text in next + own) for (w in words) assertFalse("$lang: $text", text.contains(w, ignoreCase = true))
        }
    }

    @Test
    fun `a USB drive keeps its own words`() {
        paused(networkJob(PauseReason.TARGET_DISCONNECTED, network = false))
        pauseSays("USB drive was unplugged")
        compose.onNodeWithTag("pauseNext").assertDoesNotExist()
    }

    @Test
    fun `why a place didn't open fits the place`() {
        val nextcloud = "davs://cloud.example/remote.php/dav/files/dana"
        val drive = "content://com.android.externalstorage.documents/tree/1234-ABCD%3A"

        fun why(check: OpenedTarget, ref: String?) = TargetProblem.of(check, ref)
        assertEquals(TargetProblem.UNREACHABLE, why(OpenedTarget.Unavailable, PLACE))
        assertEquals(TargetProblem.NEXTCLOUD_UNREACHABLE, why(OpenedTarget.Unavailable, nextcloud))
        assertEquals(TargetProblem.UNAVAILABLE, why(OpenedTarget.Unavailable, drive))
        assertEquals(TargetProblem.UNAVAILABLE, why(OpenedTarget.Unavailable, null))
        assertEquals(TargetProblem.REFUSED, why(OpenedTarget.Refused, PLACE))
        assertEquals(TargetProblem.NEXTCLOUD_SIGN_IN, why(OpenedTarget.Refused, nextcloud))
        assertEquals(TargetProblem.NETWORK_ON_THIS_PHONE, why(OpenedTarget.OnThisPhone, PLACE))
        assertEquals(TargetProblem.ON_THIS_PHONE, why(OpenedTarget.OnThisPhone, drive))
        assertEquals(TargetProblem.DAMAGED_MARKER, why(OpenedTarget.DamagedMarker, PLACE))
        assertEquals(TargetProblem.CERTIFICATE, why(OpenedTarget.CertificateRejected, nextcloud))
    }

    @Test
    fun `next to the photos there is a way to read how Google Photos and KeepClear go together`() {
        var opened = 0
        compose.setContent {
            KeepClearTheme {
                MoveScreen(
                    OwnerPhone.summary,
                    MoveUiState(),
                    OwnerPhone.NOW,
                    false,
                    MoveActions(onGooglePhotosHelp = { opened++ }),
                    null,
                )
            }
        }
        compose.onNodeWithTag("photosHelp").performScrollTo().performClick()
        assertEquals(1, opened)
        val topic = HelpTopics.byId(HelpTopics.GOOGLE_PHOTOS)!!
        assertEquals("no link there deletes, backs up or opens anything", emptyList<HelpLink>(), topic.links)
    }

    @Test
    fun `nothing in KeepClear asks whether Google Photos is there to decide that something is backed up`() {
        // MOVE-16: the only use of the package is opening the app the user tapped.
        val main = java.io.File("src/main/kotlin").walk().filter { it.extension == "kt" }
        val uses = main.filter { "com.google.android.apps.photos" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("MainActivity.kt"), uses)
    }
}

/** S13c: what a continued backup says when its computer can't be used, decided by the service itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS13cResumeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun reasonFor(ref: String, prepare: TestApp.() -> Unit, opens: OpenedTarget): PauseReason? {
        val t = TestApp(tmp.newFolder())
        try {
            t.prepare()
            t.app.targetOpener = { _, _ -> opens }
            val store = t.app.moveController.store
            runBlocking { store.putJob(MoveJob("j", "id", "my-pc", "KeepClear", 1, targetRef = ref)) }
            val built = Robolectric.buildService(MoveService::class.java)
            ReflectionHelpers.setField(Service::class.java, built.get(), "mApplication", t.app)
            built.create()
            built.get().onStartCommand(Intent().putExtra(MoveService.EXTRA_JOB, "j"), 0, 1)
            TestApp.awaitMain("the backup pauses") { runBlocking { store.job("j") }!!.state == JobState.PAUSED }
            return runBlocking { store.job("j") }!!.pauseReason
        } finally {
            t.close()
        }
    }

    // Without a password: the key store that seals one isn't there under Robolectric.
    private val place = SmbLocation("my-pc", "Photos")
    private val ref = SmbTargets.ref(place)

    private fun TestApp.saved(location: SmbLocation?) {
        if (location == null) app.networkDrives.clear() else app.networkDrives.save(location)
    }

    @Test
    fun `switched off is waiting, refused or forgotten is setting up again`() {
        assertEquals(PauseReason.TARGET_DISCONNECTED, reasonFor(ref, { saved(place) }, OpenedTarget.Unavailable))
        assertEquals(PauseReason.ACCESS_LOST, reasonFor(ref, { saved(place) }, OpenedTarget.Refused))
        assertEquals(PauseReason.ACCESS_LOST, reasonFor(ref, { saved(null) }, OpenedTarget.Unavailable))
        val other = place.copy(share = "Other")
        assertEquals(PauseReason.ACCESS_LOST, reasonFor(ref, { saved(other) }, OpenedTarget.Unavailable))
    }

    @Test
    fun `a USB drive that isn't there is always waited for`() {
        val drive = "content://com.android.externalstorage.documents/tree/1234-ABCD%3A"
        assertEquals(PauseReason.TARGET_DISCONNECTED, reasonFor(drive, { saved(null) }, OpenedTarget.Unavailable))
        assertTrue(OpenedTarget.isNetwork(ref) && !OpenedTarget.isNetwork(drive))
    }
}

/** S13c's screens: a computer at home that can't be reached, and the Help topic about Google Photos. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class MaintenanceS13cScreenshotTest(private val locale: String, private val night: Boolean, private val font: Float) {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String, alone: Boolean = false, content: @Composable () -> Unit) {
        val s = Shots(compose, locale, night, font)
        s.show(alone = alone) { content() }
        s.capture(name)
    }

    @Test
    fun unreachable(): Unit = shot("backup_unreachable") {
        MoveScreen(
            OwnerPhone.summary,
            MoveUiState(jobs = listOf(networkJob(PauseReason.TARGET_DISCONNECTED))),
            OwnerPhone.NOW,
            false,
            MoveActions(),
            null,
        )
    }

    @Test
    fun photosHelp(): Unit = shot("help_google_photos", alone = true) {
        HelpTopicScreen(HelpTopics.byId(HelpTopics.GOOGLE_PHOTOS)!!, onLink = {}, onBack = {})
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-night={1}-font={2}")
        fun params(): List<Array<Any>> = listOf("en", "iw").flatMap { l ->
            listOf(arrayOf<Any>(l, false, 1f), arrayOf<Any>(l, true, 1f), arrayOf<Any>(l, false, 2f))
        }
    }
}
