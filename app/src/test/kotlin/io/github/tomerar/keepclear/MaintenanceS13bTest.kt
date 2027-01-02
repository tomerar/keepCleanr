// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import android.os.Environment
import io.github.tomerar.keepclear.backup.GatewayBackupTarget
import io.github.tomerar.keepclear.backup.TargetCaps
import io.github.tomerar.keepclear.core.safety.ProtectedPaths
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.file.FileGateway
import io.github.tomerar.keepclear.engine.move.JobState
import io.github.tomerar.keepclear.engine.move.MoveEngine
import io.github.tomerar.keepclear.engine.move.MoveJob
import io.github.tomerar.keepclear.engine.move.MovePlanner
import io.github.tomerar.keepclear.engine.restore.RestoreReport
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

/**
 * MOVE-27, E-RF-*, P06, P07, P15 (S13b) in both flavors: a backup on a drive comes back into a folder picked with
 * Android's picker, through KeepClear's real classes and a stand-in for Android's own folders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [AllFilesSwitch::class])
class MaintenanceS13bTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestApp
    private lateinit var folders: FakePhoneFolders
    private lateinit var vm: MoveViewModel
    private lateinit var drive: File
    private val phone: File = Environment.getExternalStorageDirectory()
    private val app get() = t.app
    private val inside get() = File(phone, "Pictures/KeepClear Restored/Camera")
    private val contents = (0 until 3).associate { i ->
        "IMG_$i.jpg" to ByteArray(20_000 + i) { (it * (i + 7)).toByte() }
    }

    @Before
    fun setUp() {
        AllFilesSwitch.on = false
        t = TestApp(tmp.newFolder("phone"))
        drive = tmp.newFolder("drive")
        folders = FakePhoneFolders(mapOf("primary" to phone, "ABCD-1234" to drive))
        phone.listFiles()?.forEach { it.deleteRecursively() }
        File(phone, "Pictures").mkdirs()
        app.restoreSpace = { Space(allocatable = 50_000_000_000, total = 128_000_000_000) }
        app.testMode.turnOff()
        backUp()
        vm = t.viewModel(MoveViewModel::class.java)
    }

    @After
    fun tearDown() = t.close()

    private fun backUp() = runBlocking {
        val items = contents.map { (name, bytes) ->
            val f = t.file("DCIM/Camera/$name", bytes)
            ScanItem(KPath.Local(f.path), f.path, f.length(), f.lastModified())
        }
        val target = GatewayBackupTarget(FileGateway(), KPath.Local(drive.path), "d", "SanDisk", TargetCaps(true))
        val store = app.moveController.store
        store.putJob(MoveJob("j", "d", "SanDisk", MovePlanner.rootRel("Phone"), 1))
        MovePlanner.plan("j", items, "Phone", "Camera", TargetCaps(true)).forEach { store.putFile(it) }
        assertEquals(JobState.DONE, MoveEngine(app.localGateway, target, store).run("j").state)
    }

    private val step get() = vm.state.value.restore
    private val held get() = app.contentResolver.persistedUriPermissions.map { it.uri.toString() }

    private fun await(what: String, done: () -> Boolean) = try {
        TestApp.awaitMain(what, timeoutMillis = 10_000, done = done)
    } catch (e: AssertionError) {
        throw AssertionError("$step, ${vm.state.value.problem}", e)
    }

    private fun toFolderQuestion(backup: String = "ABCD-1234:") {
        vm.beginRestore(toFolder = true)
        assertEquals(RestoreStep.Pick, step)
        vm.onTreePicked(folders.tree(backup))
        await("the folder question") { step is RestoreStep.Folder }
    }

    private fun toCatalog(
        docId: String = "primary:Pictures",
        backup: String = "ABCD-1234:",
    ): RestoreStep.Catalog {
        toFolderQuestion(backup)
        vm.onRestoreFolderPicked(folders.tree(docId))
        await("the catalog") { step is RestoreStep.Catalog }
        return step as RestoreStep.Catalog
    }

    private fun restore(catalog: RestoreStep.Catalog): RestoreStep.Done {
        vm.runRestore(catalog.groups.map { it.key }.toSet())
        await("the result") { step is RestoreStep.Done && app.moveController.task.value == null }
        return step as RestoreStep.Done
    }

    private fun refused(docId: String): RestoreFolderProblem? {
        vm.onRestoreFolderPicked(folders.tree(docId))
        await("an answer about $docId") { step is RestoreStep.Folder || step is RestoreStep.Catalog }
        return (step as? RestoreStep.Folder)?.problem
    }

    @Test
    fun `without All files access the store build goes on and the other build offers both ways`() {
        vm.beginRestore()
        assertEquals(if (BuildConfig.FLAVOR == "foss") RestoreStep.NeedsAllFiles else RestoreStep.Pick, step)
    }

    @Test
    fun `everything comes back whole into the picked folder, and the access is given up at the end`() {
        t.mainThreadReads.set(0)
        val catalog = toCatalog()
        assertEquals("${phone.path}/Pictures/KeepClear Restored", catalog.folder)
        assertEquals(3, catalog.groups.sumOf { it.toRestoreFolder })
        assertEquals("nothing is written before it is chosen", emptyList<String>(), folders.touched)
        assertEquals(listOf(folders.tree("primary:Pictures").toString()), held)
        val done = restore(catalog)
        assertEquals(3, done.report.restored.size)
        assertEquals(catalog.folder, done.folder)
        assertEquals(contents.keys, inside.list()!!.toSet())
        contents.forEach { (name, bytes) -> assertTrue(name, bytes.contentEquals(File(inside, name).readBytes())) }
        // Only inside the folder, and only KeepClear's own unfinished files had another name.
        assertTrue(folders.touched.toString(), folders.touched.all { " primary:Pictures/KeepClear Restored" in it })
        assertTrue(folders.touched.none { it.startsWith("delete") })
        vm.closeRestore()
        await("the access is given up") { held.isEmpty() }
        assertNull(step)
        assertEquals(0, t.mainThreadReads.get())
        assertEquals(HistoryKind.RESTORED_FROM_BACKUP, app.history.load().events.single().kind)
    }

    @Test
    fun `the folder is listed once, not again for every photo`() {
        val catalog = toCatalog()
        folders.listed.clear()
        assertEquals(3, restore(catalog).report.restored.size)
        val camera = folders.listed.count { it == "primary:Pictures/KeepClear Restored/Camera" }
        assertTrue("listed $camera times", camera <= 1)
    }

    @Test
    fun `restoring only reads the backup, so a locked drive or a damaged marker doesn't stop it`() {
        folders.readOnly += "ABCD-1234:"
        File(drive, ".keepclear-target").writeText("not one of ours")
        assertEquals(3, restore(toCatalog()).report.restored.size)
        assertEquals(emptyList<String>(), folders.touched.filter { "ABCD-1234" in it })
    }

    @Test
    fun `the KeepClear folder itself can be picked as the backup, as the screen says`() {
        assertEquals(3, restore(toCatalog(backup = "ABCD-1234:KeepClear")).report.restored.size)
    }

    @Test
    fun `a second restore finds what is back and replaces nothing (P06)`() {
        File(inside, "x").parentFile!!.mkdirs()
        File(inside, "IMG_0.jpg").writeText("the user's own")
        val report = restore(toCatalog()).report
        assertEquals("$report", 3, report.restored.size)
        vm.closeRestore()
        assertEquals("the user's own", File(inside, "IMG_0.jpg").readText())
        assertTrue(contents.getValue("IMG_0.jpg").contentEquals(File(inside, "IMG_0 (2).jpg").readBytes()))
        assertEquals(3, toCatalog().groups.sumOf { it.alreadyThere })
    }

    @Test
    fun `in test mode it says what it would do and writes nothing (P15)`() {
        app.testMode.turnOn()
        val done = restore(toCatalog())
        assertEquals(3, done.report.simulated!!.toRestoreFolder)
        assertEquals(emptyList<String>(), folders.touched)
        assertEquals(emptyList<String>(), File(phone, "Pictures").list()!!.toList())
        assertTrue(app.history.load().events.isEmpty())
    }

    @Test
    fun `a folder that can't be used is refused with its reason, and another one works`() {
        listOf("Android/media", "WhatsApp/Media", ".KeepClearTrash", "Locked", "Alarms")
            .forEach { File(phone, it).mkdirs() }
        toFolderQuestion()
        assertEquals(RestoreFolderProblem.NOT_ON_PHONE, refused("ABCD-1234:Photos"))
        assertEquals(RestoreFolderProblem.NOT_THIS_ONE, refused("primary:Android/media"))
        assertEquals(RestoreFolderProblem.NOT_THIS_ONE, refused("primary:WhatsApp/Media"))
        assertEquals(RestoreFolderProblem.NOT_THIS_ONE, refused("primary:.KeepClearTrash"))
        folders.readOnly += "primary:Locked"
        assertEquals(RestoreFolderProblem.READ_ONLY, refused("primary:Locked"))
        folders.denied += "primary:Alarms"
        assertEquals(RestoreFolderProblem.GONE, refused("primary:Alarms"))
        assertEquals("no access is kept to a refused folder", emptyList<String>(), held)
        assertNull(refused("primary:Pictures"))
        assertTrue(step is RestoreStep.Catalog)
    }

    @Test
    fun `access taken back during the restore ends it, and choosing the folder again finishes it (P06)`() {
        val catalog = toCatalog()
        folders.before = { kind, id ->
            if (kind == "create" && id.contains(".kc-restore") && inside.list().orEmpty().size == 1) {
                folders.denied += "primary:Pictures"
            }
        }
        val stopped = restore(catalog).report
        folders.before = { _, _ -> }
        assertTrue("$stopped", stopped.folderGone)
        assertEquals(1, stopped.restored.size)
        vm.chooseOtherFolder()
        assertEquals(RestoreStep.Folder(), step)
        folders.denied.clear()
        vm.onRestoreFolderPicked(folders.tree("primary:Pictures"))
        await("the catalog") { step is RestoreStep.Catalog }
        assertEquals(1, (step as RestoreStep.Catalog).groups.sumOf { it.alreadyThere })
        assertEquals(2, restore(step as RestoreStep.Catalog).report.restored.size)
        assertEquals(contents.keys, inside.list()!!.toSet())
    }

    @Test
    fun `after KeepClear's screen was closed, a folder that is gone starts the restore again`() {
        app.moveController.results.value = app.moveController.results.value.copy(
            restore = RestoreStep.Done(RestoreReport(folderGone = true), "/storage/emulated/0/Pictures"),
        )
        vm.chooseOtherFolder()
        assertTrue("$step", step == RestoreStep.Pick || step == RestoreStep.NeedsAllFiles)
        assertNull(app.moveController.results.value.restore)
    }

    @Test
    fun `a folder nobody waits for is ignored, and never becomes a place to back up to`() {
        vm.onRestoreFolderPicked(folders.tree("primary:Pictures"))
        TestApp.settle(200)
        assertNull(step)
        assertNull(vm.state.value.picked)
        assertEquals(emptyList<String>(), held)
        // The same while it still asks for the backup.
        vm.beginRestore(toFolder = true)
        vm.onRestoreFolderPicked(folders.tree("primary:Pictures"))
        TestApp.settle(200)
        assertEquals(RestoreStep.Pick, step)
        assertEquals(emptyList<String>(), folders.touched)
    }

    @Test
    fun `access left over from a restore that was cut off ends with the next one, another feature's stays`() {
        val other = folders.tree("primary:Music")
        app.contentResolver.takePersistableUriPermission(other, 3)
        RestoreFolders.hold(app, RestoreFolder(folders.tree("primary:Old").toString(), "primary:Old", "/x/Old"))
        assertEquals(2, held.size)
        toCatalog()
        assertEquals(setOf(other.toString(), folders.tree("primary:Pictures").toString()), held.toSet())
        // A folder KeepClear may use anyway is used, and still usable afterwards.
        RestoreFolders.hold(app, RestoreFolder(other.toString(), "primary:Music", "/x/Music"))
        RestoreFolders.letGo(app)
        assertEquals(listOf(other.toString()), held)
    }

    @Test
    fun `which folders a restore may go to`() {
        val kept = ProtectedPaths(listOf("/storage/emulated/0/Keep"))

        fun check(docId: String, authority: String = FakePhoneFolders.AUTHORITY) =
            RestoreFolders.check("content://t", authority, docId, "/storage/emulated/0", kept)

        fun root(docId: String) = (check(docId) as RestoreFolders.Check.Ok).folder.root.removePrefix(
            "/storage/emulated/0/",
        )
        assertEquals("Pictures/KeepClear Restored", root("primary:Pictures"))
        assertEquals("KeepClear Restored", root("primary:"))
        assertEquals("Documents/Old/KeepClear Restored", root("home:Old"))
        assertEquals("Pictures/KeepClear Restored", root("primary:Pictures/KeepClear Restored"))
        val no = mapOf(
            "primary:Keep" to RestoreFolderProblem.NOT_THIS_ONE,
            "primary:Keep/Sub" to RestoreFolderProblem.NOT_THIS_ONE,
            "primary:Android" to RestoreFolderProblem.NOT_THIS_ONE,
            "primary:Pictures/.hidden" to RestoreFolderProblem.NOT_THIS_ONE,
            "primary:WhatsApp Business/Media" to RestoreFolderProblem.NOT_THIS_ONE,
            "primary:a/../b" to RestoreFolderProblem.NOT_THIS_ONE,
            "1234-ABCD:Photos" to RestoreFolderProblem.NOT_ON_PHONE,
            "anything" to RestoreFolderProblem.NOT_ON_PHONE,
        )
        no.forEach { (id, problem) -> assertEquals(id, RestoreFolders.Check.Refused(problem), check(id)) }
        assertEquals(
            RestoreFolders.Check.Refused(RestoreFolderProblem.NOT_ON_PHONE),
            check("primary:Pictures", "com.google.android.apps.docs.storage"),
        )
        assertFalse(RestoreFolders.START.toString().isEmpty())
    }
}
