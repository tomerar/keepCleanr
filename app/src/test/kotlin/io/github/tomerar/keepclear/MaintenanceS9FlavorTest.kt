// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import io.github.tomerar.keepclear.MaintenancePhone.Companion.MEDIA
import io.github.tomerar.keepclear.MaintenancePhone.Companion.OLD
import io.github.tomerar.keepclear.MaintenancePhone.Companion.ROOT
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.DownloadsReview
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S9.4: what each build can see and act on, for every kind of file in `docs/maintenance/FLAVOR_CAPABILITIES.md`. Runs in
 * both flavors. Android's own rule is part of the made-up phone: without All files access MediaStore lists only photos,
 * videos and audio of other apps (research 04), so the documents here have no row then.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS9FlavorTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var p: MaintenancePhone

    private val media = mapOf(
        "$ROOT/DCIM/Camera/photo.jpg" to "image/jpeg",
        "$ROOT/DCIM/Camera/video.mp4" to "video/mp4",
        "$ROOT/Music/song.mp3" to "audio/mpeg",
        "$ROOT/Download/picture.png" to "image/png",
        "$ROOT/Download/clip.mp4" to "video/mp4",
    )
    private val documents = listOf(
        "$ROOT/Download/app.apk",
        "$ROOT/Download/bundle.apks",
        "$ROOT/Download/archive.zip",
        "$ROOT/Download/paper.pdf",
        "$ROOT/Documents/letter.pdf",
        "$ROOT/Documents/table.xlsx",
    )

    @Before
    fun setUp() {
        p = MaintenancePhone(tmp.newFolder("phone"))
        media.forEach { (path, mime) -> p.add(path, mime = mime) }
        documents.forEach { p.files.addFile(it, 1_000, OLD, it.hashCode().toLong()) }
    }

    @After
    fun tearDown() = p.close()

    private fun HomeViewModel.seen() = state.value.summary?.groups.orEmpty().flatMap { it.items }.map { it.item }

    private fun home() = p.home().also {
        it.refresh()
        p.awaitShown(it)
    }

    @Test
    fun `the full access of each build`() {
        val vm = home()
        val seen = vm.seen().associateBy { it.path }
        assertEquals((if (p.walks) media.keys + documents else media.keys), seen.keys)
        assertEquals("the screen says what it can't see", p.walks, vm.state.value.allFiles == true)
        // What is acted on: the file itself, or Android's row, which Android asks the user about (M12).
        for (path in media.keys) {
            assertEquals(path, p.walks, seen.getValue(path).ref is KPath.Local)
        }
        // Downloads: everything that is in there, or only what Android shows.
        val download = vm.state.value.downloads!!.review.groups.flatMap { it.items }.map { it.item.path }.toSet()
        val known = vm.state.value.downloads!!
        assertTrue("nothing is new at the first look", known.firstLook)
        assertTrue(download.all { it in seen && it.startsWith("$ROOT/Download/") })
    }

    @Test
    fun `new downloads of every kind are listed by what each build can see`() {
        val vm = home()
        val new = listOf("new.apk", "new.apks", "new.zip", "new.pdf")
        new.forEach { p.files.addFile("$ROOT/Download/$it", 2_000) }
        p.add("$ROOT/Download/new.png", mime = "image/png", mtime = System.currentTimeMillis())
        p.scan(vm)
        val listed = vm.state.value.downloads!!.review.groups.filter { it.ruleId != DownloadsReview.EXISTING }
            .flatMap { it.items }.map { it.item.path.substringAfterLast('/') }.toSet()
        assertEquals(if (p.walks) new.toSet() + "new.png" else setOf("new.png"), listed)
    }

    @Test
    fun `selected photos are all there is, and what was known before is gone`() {
        val vm = home()
        assertEquals(if (p.walks) 11 else 5, vm.seen().size)
        p.allFiles(false)
        p.deny(*MEDIA)
        p.grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        p.media.truth().filter { !it.path.endsWith("photo.jpg") }.forEach { p.media.delete(it.id) }
        vm.refresh()
        TestApp.awaitMain("the selected photo alone") {
            vm.seen().map { it.path } ==
                listOf("$ROOT/DCIM/Camera/photo.jpg")
        }
        assertEquals(MediaAccess.PARTIAL, vm.state.value.mediaAccess)
    }

    @Test
    fun `All files access turned off leaves photos, videos and audio, as in the Play build`() {
        if (!p.walks) return
        val vm = home()
        assertTrue("$ROOT/Download/paper.pdf" in vm.seen().map { it.path })
        p.allFiles(false)
        vm.refresh()
        TestApp.awaitMain("media alone") { vm.seen().map { it.path }.toSet() == media.keys }
        assertEquals(MediaAccess.FULL, vm.state.value.mediaAccess)
        assertEquals(false, vm.state.value.allFiles)
    }

    @Test
    fun `audio refused leaves the rest, labelled as partial`() {
        p.allFiles(false)
        p.deny(Manifest.permission.READ_MEDIA_AUDIO)
        p.media.truth().filter { it.path.endsWith(".mp3") }.forEach { p.media.delete(it.id) }
        val vm = home()
        assertEquals(media.keys - "$ROOT/Music/song.mp3", vm.seen().map { it.path }.toSet())
        assertEquals(MediaAccess.PARTIAL, vm.state.value.mediaAccess)
    }

    @Test
    fun `without access nothing is shown, and nothing that was known is kept on the screen`() {
        val vm = home()
        assertTrue(vm.seen().isNotEmpty())
        p.allFiles(false)
        p.deny(*MEDIA)
        vm.refresh()
        TestApp.awaitMain("nothing shown") { vm.state.value.summary == null }
        TestApp.settle(200)
        assertEquals(MediaAccess.NONE, vm.state.value.mediaAccess)
        assertEquals(emptyList<Any>(), vm.seen())
        assertEquals(null, vm.state.value.downloads)
    }
}
