// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.os.Looper
import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.core.storage.FakeStorageGateway
import io.github.tomerar.keepclear.core.storage.KPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * S9: "Clean now" on messenger copies, through the whole app. Only the build that walks folders compares content, so the
 * other one has nothing to check here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS9DuplicateTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sent = "${MaintenancePhone.ROOT}/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent"
    private val camera = "${MaintenancePhone.ROOT}/DCIM/Camera"

    private fun HomeViewModel.items() = state.value.summary?.groups.orEmpty().flatMap { it.items }

    private fun bytes(n: Int) = ByteArray(50_000) { ((it + n) % 101).toByte() }

    @Test
    fun `a messenger copy that changed since the scan stays, and nothing is read on the main thread`() {
        val p = MaintenancePhone(tmp.newFolder("phone"))
        try {
            assumeTrue(p.walks)
            p.app.testMode.turnOff()
            for (n in 1..2) {
                for (path in listOf("$sent/$n.mp4", "$camera/$n.mp4")) {
                    p.add(path, size = 50_000, mime = "video/mp4")
                    p.files.modify(path, FakeStorageGateway.Content.Bytes(bytes(n)), MaintenancePhone.OLD)
                }
            }
            val vm = p.home()
            vm.refresh()
            p.awaitShown(vm)
            val copies = vm.state.value.summary!!.groups.flatMap { it.items }.filter { it.item.path.startsWith(sent) }
            assertEquals(listOf(Category.SAFE, Category.SAFE), copies.map { it.category })

            // Written over in place: the same size and date, and the same beginning and end.
            val changed = bytes(2).also { it[25_000] = 127 }
            p.files.modify("$sent/2.mp4", FakeStorageGateway.Content.Bytes(changed), MaintenancePhone.OLD)
            val read = ConcurrentLinkedQueue<String>()
            val onMain = AtomicInteger()
            p.files.beforeOp = { op, path ->
                if (op == FakeStorageGateway.Op.OPEN_READ) {
                    read += (path as KPath.Local).absolute
                    if (Looper.myLooper() == Looper.getMainLooper()) onMain.incrementAndGet()
                }
            }
            vm.clean(copies, userConfirmed(copies.map { it.item.path }))
            TestApp.awaitMain("cleaned") { vm.state.value.cleanResult != null && !vm.state.value.busy }

            val result = vm.state.value.cleanResult!!
            assertEquals(1, result.done.files)
            assertEquals(1, result.skipped)
            assertFalse(p.files.exists("$sent/1.mp4"))
            assertTrue(p.files.readAllBytes("$sent/2.mp4").contentEquals(changed))
            for (n in 1..2) assertTrue(p.files.exists("$camera/$n.mp4"))
            assertTrue(read.containsAll(copies.map { it.item.path }))
            assertEquals(0, onMain.get())
        } finally {
            p.close()
        }
    }

    @Test
    fun `a messenger copy confirmed before a scan that no longer finds the original stays (E-CP-10)`() {
        val p = MaintenancePhone(tmp.newFolder("phone"))
        try {
            assumeTrue(p.walks)
            p.app.testMode.turnOff()
            for (path in listOf("$sent/1.mp4", "$camera/1.mp4")) {
                p.add(path, size = 50_000, mime = "video/mp4")
                p.files.modify(path, FakeStorageGateway.Content.Bytes(bytes(1)), MaintenancePhone.OLD)
            }
            val vm = p.home()
            vm.refresh()
            p.awaitShown(vm)
            // What the confirmation shows, from this scan.
            val copy = vm.items().single { it.item.path == "$sent/1.mp4" }
            assertEquals(Category.SAFE, copy.category)

            // While it is open, the original goes, and another scan ends.
            p.remove("$camera/1.mp4")
            p.scan(vm)
            assertTrue(vm.items().none { it.item.path == "$camera/1.mp4" })
            vm.clean(listOf(copy), userConfirmed(listOf(copy.item.path)))
            TestApp.awaitMain("cleaned") { vm.state.value.cleanResult != null && !vm.state.value.busy }

            assertEquals(0, vm.state.value.cleanResult!!.done.files)
            assertEquals(1, vm.state.value.cleanResult!!.skipped)
            assertTrue("the last copy is still there", p.files.exists("$sent/1.mp4"))
        } finally {
            p.close()
        }
    }
}
