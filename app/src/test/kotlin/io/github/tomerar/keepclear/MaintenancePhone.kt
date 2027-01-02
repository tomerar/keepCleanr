// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.Manifest
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.media.MediaAccess
import io.github.tomerar.keepclear.engine.classify.ClassificationSummary
import io.github.tomerar.keepclear.engine.scan.CountingGateway
import io.github.tomerar.keepclear.engine.scan.FakeMediaStore
import io.github.tomerar.keepclear.engine.scan.ScanEvent
import io.github.tomerar.keepclear.engine.scan.Scanner
import io.github.tomerar.keepclear.engine.scan.inventory.FakeMediaCatalog
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowStatFs
import java.io.File

/** Robolectric has no "All files access": Android's own method throws there. This one answers [on]. */
@Implements(Environment::class)
class AllFilesSwitch : ShadowEnvironment() {
    companion object {
        var on = false

        @JvmStatic
        @Implementation
        fun isExternalStorageManager(): Boolean = on
    }
}

/**
 * A synthetic phone for the maintenance tests: made-up files at Android's real paths and a MediaStore with Android's
 * rules, behind KeepClear's real dependency graph and ViewModels. In the foss flavor it has All files access and its
 * folders are walked; in the play flavor only MediaStore is read, as on a phone.
 */
class MaintenancePhone(
    folder: File,
    /** The same phone when KeepClear starts again: its files, MediaStore and everything saved in the app's folder. */
    earlier: MaintenancePhone? = null,
) {
    val files: FakeStorageGateway = earlier?.files ?: FakeStorageGateway()
    val counted = CountingGateway(files)
    val media: FakeMediaStore = earlier?.media ?: FakeMediaStore(PRIMARY)
    val catalog = FakeMediaCatalog(media) { listOf(PRIMARY) }
    val walks = BuildConfig.FLAVOR == "foss"
    private val test = TestApp(folder)
    val app: KeepClearApplication get() = test.app
    private var nextId: Long = earlier?.nextId ?: 1L

    private val shadow get() = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

    init {
        files.mkdirs(ROOT)
        app.gatewayWrapper = { counted }
        app.volumeRootsOverride = listOf(ROOT)
        app.mediaSourceOverride = media
        app.mediaCatalogOverride = catalog
        free(blocks = 4_000_000)
        shadow.grantPermissions(*MEDIA)
        allFiles(walks)
    }

    /** 64 GB with [blocks] blocks of 4 kB free. */
    fun free(blocks: Int) = ShadowStatFs.registerStats(app.filesDir, 16_000_000, blocks, blocks)

    /** A file on the phone that MediaStore knows; returns its MediaStore id. */
    fun add(
        path: String,
        size: Long = 1_000,
        mtime: Long = OLD,
        mime: String? = null,
        favorite: Boolean = false,
        /** Files with the same size and [content] hold the same bytes. */
        content: Long = path.hashCode().toLong(),
    ): Long {
        files.addFile(path, size, mtime, content)
        media.put(nextId, path, size, mtime, mime = mime, favorite = favorite)
        return nextId++
    }

    fun remove(path: String) {
        runBlocking { files.delete(KPath.Local(path)) }
        media.truth().filter { it.path == path }.forEach { media.delete(it.id) }
    }

    /** Android's "All files access" switch for KeepClear ([AllFilesSwitch] must be among the test's shadows). */
    fun allFiles(on: Boolean) {
        AllFilesSwitch.on = on
        check(MediaAccess.hasAllFiles() == on) { "add shadows = [AllFilesSwitch::class] to @Config" }
    }

    /** Replaces a file's content, with MediaStore noticing. */
    fun replace(path: String, size: Long, mtime: Long) {
        runBlocking { files.delete(KPath.Local(path)) }
        files.addFile(path, size, mtime)
        media.truth().filter { it.path == path }.forEach { row ->
            media.update(row.id) { it.copy(size = size, mtimeMillis = mtime) }
        }
    }

    fun grant(vararg permissions: String) = shadow.grantPermissions(*permissions)

    fun deny(vararg permissions: String) = shadow.denyPermissions(*permissions)

    fun home(): HomeViewModel = test.viewModel(HomeViewModel::class.java)

    fun <T : androidx.lifecycle.ViewModel> viewModel(type: Class<T>): T = test.viewModel(type)

    /** Returns when the scan [vm] is asked for has been shown. */
    fun scan(vm: HomeViewModel) {
        vm.scan()
        awaitShown(vm)
    }

    fun awaitShown(vm: HomeViewModel) {
        TestApp.settle(20)
        TestApp.awaitMain("the scan is shown") {
            // The job ends after the result and the time of the scan are in place, however slow the computer is.
            vm.state.value.scan is ScanState.Done && vm.state.value.summary != null && vm.scanJob?.isActive != true
        }
        // The new classification replaces the old one a moment after the scan is done.
        TestApp.settle(150)
    }

    /** What an independent full scan of this phone says, through the same rules; shares nothing with the inventory. */
    fun truth(): Set<String> = runBlocking {
        val roots = if (walks) listOf(KPath.Local(ROOT)) else emptyList()
        val items = Scanner(files, media).scan(roots).toList().filterIsInstance<ScanEvent.Batch>().flatMap { it.items }
        classifyRun(files, homeClassifier(app), items, System.currentTimeMillis()).first.lines()
    }

    fun close() = test.close()

    companion object {
        const val ROOT = "/storage/emulated/0"
        const val PRIMARY = "external_primary"

        /** 14 November 2023: old enough that no rule treats it as recent. */
        const val OLD = 1_700_000_000_000L
        val MEDIA = arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
        )

        /** Every classified item with everything a screen shows of it. */
        fun ClassificationSummary.lines(): Set<String> = groups.flatMap { g ->
            g.items.map { "${it.category}|${it.ruleId}|${it.item.path}|${it.item.size}|${it.item.isFavorite}" }
        }.toSet()
    }
}
