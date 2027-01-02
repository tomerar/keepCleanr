// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import io.github.tomerar.keepclear.backup.BackupTarget
import io.github.tomerar.keepclear.backup.GatewayBackupTarget
import io.github.tomerar.keepclear.backup.TargetCaps
import io.github.tomerar.keepclear.backup.saf.TargetKind
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.StorageException
import io.github.tomerar.keepclear.core.storage.file.FileGateway
import io.github.tomerar.keepclear.engine.move.CheckResult
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveEngine
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.MovePlanner
import io.github.tomerar.keepclear.engine.restore.Space
import io.github.tomerar.keepclear.engine.scan.ScanItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Maintenance S8a in both flavors: the practice restore in the app, on real files in temporary folders. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MaintenanceS8aTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestApp
    private lateinit var home: File
    private lateinit var vm: MoveViewModel
    private val app get() = t.app
    private val scratch get() = File(app.cacheDir, "trial")

    @Before
    fun setUp() {
        t = TestApp(tmp.newFolder("phone"))
        home = tmp.newFolder("home")
        app.trialSpace = { Space(allocatable = 50_000_000_000, total = 128_000_000_000) }
        answers()
        backUp()
        vm = t.viewModel(MoveViewModel::class.java)
        TestApp.awaitMain("the backup is shown") { vm.state.value.jobs.isNotEmpty() }
    }

    @After
    fun tearDown() = t.close()

    private fun answers(target: BackupTarget = place()) {
        app.targetOpener = { _, _ -> OpenedTarget.Ok(target, TargetKind.NETWORK) }
    }

    private fun place(id: String = "home-1", read: ((String, InputStream) -> InputStream)? = null): BackupTarget {
        val plain =
            GatewayBackupTarget(
                FileGateway(),
                KPath.Local(home.path),
                id,
                "pc",
                TargetCaps(true, readsFromServer = true),
            )
        if (read == null) return plain
        return object : BackupTarget by plain {
            override suspend fun openRead(rel: String) = read(rel, plain.openRead(rel))
        }
    }

    private fun backUp() = runBlocking {
        val items = (0 until 5).map { i ->
            val f = File(t.root, "DCIM/Camera/IMG_$i.jpg")
            f.parentFile!!.mkdirs()
            f.writeBytes(ByteArray(40_000 + i) { (it * (i + 7)).toByte() })
            ScanItem(KPath.Local(f.path), f.path, f.length(), f.lastModified())
        }
        val store = app.moveController.store
        store.putJob(MoveJob("j", "home-1", "pc", MovePlanner.rootRel("Phone"), 1, targetRef = "smb://pc/share/"))
        MovePlanner.plan("j", items, "Phone", "Camera", TargetCaps(true)).forEach { store.putFile(it) }
        assertEquals(JobState.DONE, MoveEngine(app.localGateway, place(), store).run("j").state)
    }

    private fun files(dir: File) =
        dir.walkTopDown().filter { it.isFile }.associate { it.path to it.readBytes().toList() }

    private fun practise(): TrialUi {
        vm.tryRestore("j")
        TestApp.awaitMain("the practice ended") {
            vm.state.value.task == null && vm.state.value.trial.let { it != null && it !is TrialUi.Running }
        }
        return vm.state.value.trial!!
    }

    private fun report() = (practise() as TrialUi.Done).report

    @Test
    fun `it also runs in test mode, changes no file anywhere and is remembered`() {
        assertTrue(app.testMode.isOn)
        t.mainThreadReads.set(0) // making the backup for this test read on this thread
        val before = files(t.root) to files(home)
        assertTrue(report().passed)
        assertEquals(before, files(t.root) to files(home))
        assertEquals(emptyMap<String, Any>(), files(scratch))
        TestApp.awaitMain("remembered") { vm.state.value.lastTrial != null }
        val last = app.trials.load()!!
        assertEquals(3 to 0, last.tried to last.damaged)
        assertEquals("home-1", last.targetId)
        assertEquals("never read on the main thread", 0, t.mainThreadReads.get())
        // It opens no door to freeing: no copy counts as checked a second time.
        assertFalse(vm.state.value.jobs.single().canFree)
    }

    @Test
    fun `damaged copies are said, remembered and then seen as fixed`() {
        val copies = home.walkTopDown().filter { it.name.endsWith(".jpg") }.toList()
        val good = copies.associateWith { it.readBytes() }
        copies.forEach { f -> f.writeBytes(good.getValue(f).clone().also { it[100]++ }) }
        assertEquals(3, report().damaged)
        assertFalse(app.trials.load()!!.passed)
        good.forEach { (f, bytes) -> f.writeBytes(bytes) }
        assertTrue(report().passed)
        assertTrue(app.trials.load()!!.passed)
    }

    @Test
    fun `after damage only a whole check that finds every copy right offers another practice`() {
        val copies = home.walkTopDown().filter { it.name.endsWith(".jpg") }.toList()
        val good = copies.associateWith { it.readBytes() }

        fun check(): CheckResult {
            vm.checkBackup("j")
            TestApp.awaitMain("the check ended") {
                vm.state.value.task == null && vm.state.value.check is BackupCheck.Done
            }
            return (vm.state.value.check as BackupCheck.Done).result.also { vm.cancelCheck() }
        }

        fun guide() = BackupGuide.of(vm.state.value.jobs.single(), true, vm.state.value.lastTrial)
        copies.forEach { f -> f.writeBytes(good.getValue(f).clone().also { it[100]++ }) }
        assertEquals(3, report().damaged)
        good.forEach { (f, bytes) -> if (f != copies.first()) f.writeBytes(bytes) }
        assertEquals(1, check().damaged)
        assertFalse("one copy is still damaged", app.trials.load()!!.passed)

        // The damaged one is copied again.
        val again = runBlocking { MoveEngine(app.localGateway, place(), app.moveController.store).run("j") }
        assertEquals(JobState.DONE, again.state)
        assertEquals(CheckResult(5, 0, 0), check())
        TestApp.awaitMain("another practice is offered") { guide().next == GuideStep.TRIAL }
        assertNull(app.trials.load())
        // A practice that passed is not forgotten by a later check.
        assertTrue(report().passed)
        check()
        assertTrue(app.trials.load()!!.passed)
    }

    @Test
    fun `no answer, another drive and a lost connection say nothing and keep what was known`() {
        assertTrue(report().passed)
        val known = app.trials.load()
        app.targetOpener = { _, _ -> OpenedTarget.Unavailable }
        assertEquals(TrialUi.NotThere("j"), practise())
        // Another computer with the same name and folder: not read, and its connection closed again.
        var closed = false
        answers(object : BackupTarget by place(id = "home-2", read = { rel, _ -> error("read $rel") }) {
            override suspend fun close() {
                closed = true
            }
        })
        assertEquals(TrialUi.NotThere("j"), practise())
        assertTrue(closed)
        answers(
            place { rel, input ->
                if (rel.endsWith(".jpg")) throw StorageException.Disconnected(KPath.Local("/$rel"))
                input
            },
        )
        assertTrue(report().interrupted)
        assertEquals(known, app.trials.load())
        assertEquals(emptyMap<String, Any>(), files(scratch))
    }

    @Test
    fun `too little room or no backup there tries nothing`() {
        app.trialSpace = { null }
        assertTrue(report().notEnoughRoom)
        app.trialSpace = { Space(allocatable = 50_000_000_000, total = 128_000_000_000) }
        home.walkBottomUp().filter { it != home }.forEach { it.delete() }
        assertTrue(report().noBackup)
        assertNull(app.trials.load())
    }

    @Test
    fun `stopping it leaves no copy and no result, and it can be started again`() {
        val reading = CountDownLatch(1)
        answers(
            place { rel, input ->
                if (rel.endsWith(".jpg")) {
                    reading.countDown()
                    Thread.sleep(300)
                }
                input
            },
        )
        vm.tryRestore("j")
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        TestApp.awaitMain("shown as running") { vm.state.value.trial is TrialUi.Running }
        vm.stopTrial()
        TestApp.awaitMain("ended") { vm.state.value.task == null && vm.state.value.trial == null }
        assertEquals(emptyMap<String, Any>(), files(scratch))
        assertNull(app.trials.load())
        answers()
        assertTrue(report().passed)
    }
}
