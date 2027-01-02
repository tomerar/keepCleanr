// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.engine.classify.Classifier
import io.github.tomerar.keepclear.engine.scan.ScanItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/**
 * S11c (UI-3, A11Y-1): one file's page in {en, he} × {light, dark}, and the journeys that had no picture on a small
 * phone with the largest text (320 dp, 200 %), in Hebrew.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class MaintenanceS11cScreenshotTest(private val locale: String, private val night: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val path = "/storage/emulated/0/Pictures/Screenshots/צילום מסך (12) final.png"
    private val item = Classifier().classify(
        ScanItem(KPath.Local(path), path, 4_200_000, OwnerPhone.NOW - 90 * OwnerPhone.DAY),
        now = OwnerPhone.NOW,
    )

    @Test
    fun preview() {
        val s = Shots(compose, locale, night)
        s.show { PreviewScreen(item, onBack = {}) }
        s.capture("preview")
    }

    /** Android refused and won't ask again: what is missing, and the way to its settings. */
    @Test
    fun refused() {
        val s = Shots(compose, locale, night)
        s.show { RefusedAccessSheet(RefusedAccess.PHOTOS, {}, {}) }
        s.capture("refused_photos")
    }

    private fun small(block: Shots.() -> Unit) {
        if (night || locale != "iw") return
        Shots(compose, locale, night, fontScale = 2f).block()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallIntro() {
        small { introPage(1) }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallSettings() {
        small { settings() }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallApps() {
        small { apps() }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallRestore() {
        small { restore() }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallHistory() {
        small {
            show { HistoryScreen(H3ScreenshotTest.ownerHistory, onBack = {}, zone = ZoneId.of("UTC")) }
            capture("history")
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun smallPreview() {
        small {
            show { PreviewScreen(item, onBack = {}) }
            capture("preview")
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-night={1}")
        fun params(): List<Array<Any>> = listOf("en", "iw").flatMap { l -> listOf(false, true).map { arrayOf(l, it) } }
    }
}
