// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.backup.smb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** M15: opening a network drive: its marker gives it an identity; damaged markers are never overwritten. */
class SmbTargetsTest {
    private val env = SmbTestEnv.location()

    private fun fresh() = env!!.copy(folder = "KeepClear-${UUID.randomUUID()}/backup")

    @Test
    fun `the first open creates the folder and a marker, the next one finds the same identity`(): Unit = runBlocking {
        assumeTrue(env != null)
        val place = fresh()
        val first = SmbTargets.open(place, "NAS", timeoutSeconds = 10) as SmbCheck.Ok
        val again = SmbTargets.open(place, "NAS", timeoutSeconds = 10) as SmbCheck.Ok
        assertEquals(first.target.id, again.target.id)
        assertTrue(first.target.id.startsWith(SmbTargets.ref(place) + "|"))
        // A different folder is a different target, even on the same share.
        val other = SmbTargets.open(fresh(), "NAS", timeoutSeconds = 10) as SmbCheck.Ok
        assertTrue(other.target.id != first.target.id)
    }

    @Test
    fun `a damaged marker is reported and left alone (SEC-3)`(): Unit = runBlocking {
        assumeTrue(env != null)
        val place = fresh()
        val raw = SmbBackupTarget(place, id = "raw", label = "raw", timeoutSeconds = 10)
        raw.mkdirs("")
        raw.create(SmbTargets.MARKER).use { it.write("not a marker".toByteArray()) }
        assertEquals(SmbCheck.DamagedMarker, SmbTargets.open(place, "NAS", timeoutSeconds = 10))
        assertEquals("not a marker", raw.openRead(SmbTargets.MARKER).use { String(it.readBytes()) })
        raw.close()
    }

    @Test
    fun `a place opened to restore from is only read (S13c)`(): Unit = runBlocking {
        assumeTrue(env != null)

        suspend fun reading(place: SmbLocation) =
            (SmbTargets.open(place, "NAS", timeoutSeconds = 10, reading = true) as SmbCheck.Ok).target

        suspend fun SmbBackupTarget.text(rel: String) = openRead(rel).use { String(it.readBytes()) }

        // Nothing there yet: nothing is made, and the restore finds no backup.
        val place = fresh()
        val empty = reading(place)
        assertNull(empty.stat(""))
        assertEquals(SmbTargets.ref(place) + "|" + SmbTargets.READING, empty.id)
        assertNull("no id of a real backup", SmbTargets.parseMarker(SmbTargets.READING.toByteArray()))
        empty.close()

        // A backup whose marker is gone or damaged can still be read: every file is checked against its list.
        val raw = SmbBackupTarget(place, id = "raw", label = "raw", timeoutSeconds = 10)
        raw.mkdirs("")
        raw.create("photo.jpg").use { it.write("photo".toByteArray()) }
        val without = reading(place)
        assertEquals("photo", without.text("photo.jpg"))
        without.close()
        assertEquals(listOf("photo.jpg"), raw.list("").map { it.name })

        raw.create(SmbTargets.MARKER).use { it.write("not a marker".toByteArray()) }
        val damaged = reading(place)
        assertEquals("photo", damaged.text("photo.jpg"))
        damaged.close()
        assertEquals("not a marker", raw.text(SmbTargets.MARKER))
        raw.close()
    }

    @Test
    fun `a wrong password is Refused, a dead address Unreachable`(): Unit = runBlocking {
        assumeTrue(env != null)
        assertEquals(SmbCheck.Refused, SmbTargets.open(fresh().copy(password = "wrong"), "NAS", timeoutSeconds = 10))
        assertEquals(SmbCheck.Unreachable, SmbTargets.open(fresh().copy(port = 1), "NAS", timeoutSeconds = 3))
    }

    @Test
    fun `a share at this machine's own address is OnThisPhone, never Unreachable (D3)`(): Unit = runBlocking {
        val own = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
        assumeTrue("no non-loopback address on this machine", own != null)
        // The app's rule (no test opt-in): the text passes, the socket refuses before connecting.
        val place = SmbLocation(own!!.hostAddress.orEmpty(), "photos", user = "me", password = "pw", port = 4445)
        assertEquals(SmbCheck.OnThisPhone, SmbTargets.open(place, "NAS", timeoutSeconds = 3))
    }

    @Test
    fun `marker parsing is strict`() {
        assertEquals(
            "0123456789abcdef0123456789abcdef",
            SmbTargets.parseMarker("0123456789abcdef0123456789abcdef\n".toByteArray()),
        )
        assertNull(SmbTargets.parseMarker("0123456789ABCDEF0123456789ABCDEF".toByteArray()))
        assertNull(SmbTargets.parseMarker(ByteArray(65) { '0'.code.toByte() }))
        assertNull(SmbTargets.parseMarker("x".toByteArray()))
    }
}
