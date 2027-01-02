// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(ThisDeviceInTests::class)

package io.github.tomerar.keepclear.backup.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import io.github.tomerar.keepclear.backup.net.TestsOnThisDevice
import io.github.tomerar.keepclear.backup.net.ThisDeviceInTests
import io.github.tomerar.keepclear.core.storage.StorageException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.EnumSet
import java.util.UUID

/**
 * M15 against a real Samba server (scripts/samba-test-server.sh; signing required, like Windows 11). CI always
 * starts one; without it these tests are skipped locally, but never in CI (see [SmbTestServerPresentTest]).
 */
class SmbBackupTargetTest {
    private val env = SmbTestEnv.location()
    private lateinit var target: SmbBackupTarget
    private val run = "run-${UUID.randomUUID()}"

    @Before
    fun setUp() {
        assumeTrue("no Samba test server", env != null)
        target = SmbBackupTarget(env!!.copy(folder = ""), id = "smb-test", label = "Test share", timeoutSeconds = 10)
        runBlocking { target.mkdirs(run) }
    }

    @After
    fun tearDown(): Unit = runBlocking { if (::target.isInitialized) target.close() }

    private inline fun <reified T : StorageException> expect(noinline block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("expected ${T::class.java.simpleName}")
        } catch (e: StorageException) {
            if (e !is T) throw AssertionError("expected ${T::class.java.simpleName}, got $e", e)
        }
    }

    /**
     * Issue #36: once on CI (PR #33) a folder was still listed right after delete() returned (not reproduced locally in 52
     * runs and 2,000 stress iterations). If it happens again, this message says what was left, whether a stat still
     * sees it, and whether it disappears on its own, so the cause can be told apart (delete still pending on the
     * server vs. a stale listing vs. something else in the folder). Never retried into a pass.
     */
    private suspend fun assertGone(dir: String, name: String) {
        val left = target.list(dir).map { it.name }
        if (left.isEmpty()) return
        val stat = runCatching { target.stat("$dir/$name") }
        var waitedMs = 0
        while (waitedMs < 2_000 && runCatching { target.list(dir).isNotEmpty() }.getOrDefault(true)) {
            Thread.sleep(50)
            waitedMs += 50
        }
        val after = runCatching { target.list(dir).map { it.name } }
        throw AssertionError(
            "still listed right after delete(): $left; stat of '$name' = $stat; after ${waitedMs}ms the listing is " +
                "$after (see the uploaded Samba logs)",
        )
    }

    @Test
    fun `a copy reads back byte-exact over the network`(): Unit = runBlocking {
        val bytes = ByteArray(3_000_000) { (it * 31).toByte() }
        target.create("$run/a.bin").use { it.write(bytes) }
        assertArrayEquals(bytes, target.openRead("$run/a.bin").use { it.readBytes() })
        assertEquals(bytes.size.toLong(), target.stat("$run/a.bin")!!.size)
        assertTrue(target.stat("$run/a.bin")!!.mtimeMillis > 0)
    }

    @Test
    fun `create never overwrites`(): Unit = runBlocking {
        target.create("$run/a.txt").use { it.write("one".toByteArray()) }
        expect<StorageException.AlreadyExists> { target.create("$run/a.txt") }
        // Windows rules: names differing only in case collide too.
        expect<StorageException.AlreadyExists> { target.create("$run/A.TXT") }
        assertArrayEquals("one".toByteArray(), target.openRead("$run/a.txt").use { it.readBytes() })
    }

    @Test
    fun `rename never overwrites and moves within the share`(): Unit = runBlocking {
        target.create("$run/a").use { it.write(1) }
        target.create("$run/b").use { it.write(2) }
        expect<StorageException.AlreadyExists> { target.rename("$run/a", "$run/b") }
        target.mkdirs("$run/sub/deeper")
        target.rename("$run/a", "$run/sub/deeper/c")
        assertNull(target.stat("$run/a"))
        assertEquals(1, target.openRead("$run/sub/deeper/c").use { it.read() })
    }

    @Test
    fun `list, delete files and empty folders, but not full ones`(): Unit = runBlocking {
        target.mkdirs("$run/d")
        target.create("$run/d/f").use { it.write(1) }
        assertEquals(listOf("d"), target.list(run).map { it.name })
        assertTrue(target.list(run).single().isDirectory)
        expect<StorageException.NotEmpty> { target.delete("$run/d") }
        target.delete("$run/d/f")
        target.delete("$run/d")
        assertGone(run, "d")
        expect<StorageException.NotFound> { target.delete("$run/d") }
    }

    @Test
    fun `a listing is never older than the last change (issue 36)`(): Unit = runBlocking {
        // On a server with SMB3 directory leases (Samba 4.22) this failed within the first few turns before S13c.
        repeat(40) {
            target.mkdirs("$run/d")
            target.create("$run/d/f").use { it.write(1) }
            assertEquals(listOf("d"), target.list(run).map { it.name })
            target.delete("$run/d/f")
            target.delete("$run/d")
            assertGone(run, "d")
        }
    }

    /** A file or folder somebody on the computer has open, by their own connection. */
    private fun held(rel: String, folder: Boolean, letsDelete: Boolean, block: suspend () -> Unit) {
        val env = env!!
        SMBClient(target.config()).use { client ->
            val session = client.connect(env.host, env.port)
                .authenticate(AuthenticationContext(env.user, env.password.toCharArray(), null))
            val share = session.connectShare(env.share) as DiskShare
            val shared = if (letsDelete) SMB2ShareAccess.ALL else EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ)
            val path = rel.replace('/', '\\')
            val read = EnumSet.of(AccessMask.GENERIC_READ)
            val open = if (folder) {
                share.openDirectory(path, read, null, shared, SMB2CreateDisposition.FILE_OPEN, null)
            } else {
                share.openFile(path, read, null, shared, SMB2CreateDisposition.FILE_OPEN, null)
            }
            open.use { runBlocking { block() } }
        }
    }

    @Test
    fun `a file that is open elsewhere gives its name free at once (S13c)`(): Unit = runBlocking {
        target.create("$run/a").use { it.write(1) }
        held("$run/a", folder = false, letsDelete = true) {
            target.delete("$run/a")
            assertNull(target.stat("$run/a"))
            target.create("$run/a").use { it.write(2) }
            assertEquals(2, target.openRead("$run/a").use { it.read() })
        }
        assertEquals("the old one went when it was let go", listOf("a"), target.list(run).map { it.name })
        held("$run/a", folder = false, letsDelete = false) {
            expect<StorageException.Io> { target.delete("$run/a") }
        }
        assertEquals("not deleted, and it says so", 2, target.openRead("$run/a").use { it.read() })
    }

    @Test
    fun `a folder that is open elsewhere is never called deleted while it is there (issue 36)`(): Unit = runBlocking {
        target.mkdirs("$run/d")
        held("$run/d", folder = true, letsDelete = true) {
            expect<StorageException.Io> { target.delete("$run/d") }
            assertEquals(listOf("d"), target.list(run).map { it.name })
        }
        target.delete("$run/d")
        assertGone(run, "d")
    }

    @Test
    fun `a new file can get its name while something on the computer reads it (S13c)`(): Unit = runBlocking {
        target.create("$run/new").use { it.write(7) }
        held("$run/new", folder = false, letsDelete = true) { target.rename("$run/new", "$run/named") }
        assertEquals(7, target.openRead("$run/named").use { it.read() })
    }

    @Test
    fun `Hebrew and emoji names round-trip`(): Unit = runBlocking {
        val name = "תמונה של אמא 🎂.jpg"
        target.create("$run/$name").use { it.write(9) }
        assertEquals(listOf(name), target.list(run).map { it.name })
    }

    @Test
    fun `reading a missing file or a folder fails with a storage error`(): Unit = runBlocking {
        expect<StorageException.NotFound> { target.openRead("$run/missing").close() }
        target.mkdirs("$run/folder")
        expect<StorageException.IsADirectory> { target.openRead("$run/folder").close() }
        assertNull(target.stat("$run/missing"))
    }

    @Test
    fun `a share the server dropped is reconnected, not reused forever (PR 24 review)`(): Unit = runBlocking {
        val conf = System.getenv("KEEPCLEAR_SMB_CONF")
        val dropShare = System.getenv("KEEPCLEAR_SMB_DROP_SHARE")
        assumeTrue("needs the test server's smb.conf", conf != null && dropShare != null)
        // Its own share: Gradle runs debug and release unit tests in parallel against the same server, and closing
        // the shared share would cut off the other run mid-test.
        val target = SmbBackupTarget(env!!.copy(share = dropShare!!), id = "drop", label = "drop", timeoutSeconds = 10)
        target.mkdirs(run)
        target.create("$run/a").use { it.write(1) }
        // The server closes the share but keeps the TCP connection: smbj still thinks it is connected.
        val sudo = if (System.getProperty("user.name") == "root") emptyList() else listOf("sudo", "-n")
        val closed = ProcessBuilder(sudo + listOf("smbcontrol", "-s", conf!!, "smbd", "close-share", dropShare))
            .redirectErrorStream(true).start().waitFor()
        assertEquals(0, closed)
        // A call may see the dropped share (and says so); after that, KeepClear connects again. Without
        // reconnecting, every call would fail. (The parallel release-variant run of this test may drop the share
        // once more, so a few calls are allowed.)
        val size = (1..3).firstNotNullOfOrNull { runCatching { target.stat("$run/a")?.size }.getOrNull() }
        assertEquals(1L, size)
        target.close()
    }

    @Test
    fun `free space is reported`(): Unit = runBlocking {
        assertNotNull(target.freeBytes())
        assertTrue(target.freeBytes()!! > 0)
    }

    @Test
    fun `a wrong password is refused, never treated as a missing drive`(): Unit = runBlocking {
        val wrong = SmbBackupTarget(env!!.copy(password = "wrong"), id = "x", label = "x", timeoutSeconds = 10)
        expect<StorageException.PermissionDenied> { wrong.stat("") }
        wrong.close()
    }

    @Test
    fun `an unreachable server means the drive is gone for now (pause, never delete)`(): Unit = runBlocking {
        val off = SmbBackupTarget(env!!.copy(port = 1), id = "x", label = "x", timeoutSeconds = 3)
        expect<StorageException.Disconnected> { off.stat("") }
        off.close()
    }

    @Test
    fun `the session is signed by the server's real user, encrypted when offered (D3)`(): Unit = runBlocking {
        // Every operation above ran with signing required; here the session itself is looked at.
        target.stat("")
        val session = target.sessionForTests()!!
        assertFalse(session.isGuest)
        assertFalse(session.isAnonymous)
        assertTrue(session.isSigningRequired || session.shouldEncryptData())
        assertTrue(target.caps.canFreeOriginals)
    }
}

/** Fails in CI when the Samba server is missing, so the integration tests above can't be skipped silently there. */
class SmbTestServerPresentTest {
    @Test
    fun `CI provides the Samba test server`() {
        if (System.getenv("CI") ==
            "true"
        ) {
            assertNotNull("start scripts/samba-test-server.sh in CI", SmbTestEnv.location())
        }
    }
}

/** Pure checks, no server needed. */
class SmbLocationTest {
    @Test
    fun `only plain host names and addresses are accepted (ADR 0011 network rule)`() {
        listOf("nas", "192.168.1.20", "my-pc.local", "NAS-01").forEach { assertTrue(it, SmbHosts.isPlainHost(it)) }
        listOf("", "smb://nas", "nas/share", "user@nas", "nas:445", "999.1.1.1", "-nas", "a..b", "nas ").forEach {
            assertFalse(it, SmbHosts.isPlainHost(it))
        }
    }

    @Test
    fun `the password never appears in logs`() {
        val l = SmbLocation("nas", "photos", user = "me", password = "s3cret")
        assertFalse(l.toString().contains("s3cret"))
    }
}

internal object SmbTestEnv {
    fun location(): SmbLocation? {
        val host = System.getenv("KEEPCLEAR_SMB_HOST") ?: return null
        return SmbLocation(
            host = host,
            share = System.getenv("KEEPCLEAR_SMB_SHARE") ?: return null,
            user = System.getenv("KEEPCLEAR_SMB_USER").orEmpty(),
            password = System.getenv("KEEPCLEAR_SMB_PASSWORD").orEmpty(),
            port = System.getenv("KEEPCLEAR_SMB_PORT")?.toInt() ?: 445,
            // The test Samba runs on this machine's loopback (D3: only tests may do that).
            hosts = TestsOnThisDevice,
        )
    }
}
