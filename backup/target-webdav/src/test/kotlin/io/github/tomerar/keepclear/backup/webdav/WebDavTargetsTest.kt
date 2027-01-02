// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(ThisDeviceInTests::class)

package io.github.tomerar.keepclear.backup.webdav

import io.github.tomerar.keepclear.backup.net.TestsOnThisDevice
import io.github.tomerar.keepclear.backup.net.ThisDeviceInTests
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.UUID

/** M17: opening a WebDAV folder: its marker gives it an identity; damaged markers are never overwritten. */
class WebDavTargetsTest {
    private val server = FakeDavServer()

    @AfterEach
    fun stop() = server.close()

    private fun fresh() = server.location("KeepClear-${UUID.randomUUID()}/backup")

    @Test
    fun `the first open creates the folder and a marker, the next one finds the same identity`(): Unit = runBlocking {
        val place = fresh()
        val first = WebDavTargets.open(place, "Cloud", timeoutSeconds = 5).shouldBeInstanceOf<WebDavCheck.Ok>()
        val again = WebDavTargets.open(place, "Cloud", timeoutSeconds = 5).shouldBeInstanceOf<WebDavCheck.Ok>()
        first.target.id shouldBe again.target.id
        first.target.id shouldStartWith WebDavTargets.ref(place) + "|"
        val other = WebDavTargets.open(fresh(), "Cloud", timeoutSeconds = 5).shouldBeInstanceOf<WebDavCheck.Ok>()
        other.target.id shouldNotBe first.target.id
    }

    @Test
    fun `a damaged marker is reported and left alone (SEC-3)`(): Unit = runBlocking {
        val folder = "KeepClear-${UUID.randomUUID()}"
        val place = server.location(folder)
        WebDavBackupTarget(place, "raw", "raw", timeoutSeconds = 5).mkdirs("")
        server.putFile("$folder/${WebDavTargets.MARKER}", "not a marker".toByteArray())
        WebDavTargets.open(place, "Cloud", timeoutSeconds = 5) shouldBe WebDavCheck.DamagedMarker
        server.bytes("$folder/${WebDavTargets.MARKER}")!!.toString(Charsets.UTF_8) shouldBe "not a marker"
    }

    @Test
    fun `a place opened to restore from is only read (S13c)`(): Unit = runBlocking {
        val folder = "KeepClear-${UUID.randomUUID()}"
        val place = server.location(folder)
        // Nothing there yet: nothing is made, and the restore finds no backup.
        val empty = WebDavTargets.open(place, "Cloud", timeoutSeconds = 5, reading = true)
            .shouldBeInstanceOf<WebDavCheck.Ok>()
        empty.target.stat("") shouldBe null
        empty.target.id shouldBe WebDavTargets.ref(place) + "|" + WebDavTargets.READING
        WebDavTargets.parseMarker(WebDavTargets.READING.toByteArray()) shouldBe null

        // A backup whose marker is damaged can still be read: every file is checked against its list.
        WebDavBackupTarget(place, "raw", "raw", timeoutSeconds = 5).mkdirs("")
        server.putFile("$folder/photo.jpg", "photo".toByteArray())
        server.putFile("$folder/${WebDavTargets.MARKER}", "not a marker".toByteArray())
        val damaged = WebDavTargets.open(place, "Cloud", timeoutSeconds = 5, reading = true)
            .shouldBeInstanceOf<WebDavCheck.Ok>()
        damaged.target.openRead("photo.jpg").use { String(it.readBytes()) } shouldBe "photo"
        server.bytes("$folder/${WebDavTargets.MARKER}")!!.toString(Charsets.UTF_8) shouldBe "not a marker"
    }

    @Test
    fun `a wrong password is Refused, a dead address Unreachable`(): Unit = runBlocking {
        WebDavTargets.open(server.location("x", password = "wrong"), "Cloud", timeoutSeconds = 5) shouldBe
            WebDavCheck.Refused
        val dead = WebDavLocation("http://127.0.0.1:1/dav", "u", "p", hosts = TestsOnThisDevice)
        WebDavTargets.open(dead, "Cloud", timeoutSeconds = 2) shouldBe WebDavCheck.Unreachable
    }

    @Test
    fun `a place that is this machine's own address is OnThisPhone, nothing is sent (D3)`(): Unit = runBlocking {
        // The test server listens on loopback; an app-rule location can't even be built for it, so take the
        // machine's LAN address: the text check passes, the socket refuses it.
        val own = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
        org.junit.jupiter.api.Assumptions.assumeTrue(own != null, "no non-loopback address on this machine")
        val place = WebDavLocation("https://${own!!.hostAddress}:${server.port}/dav", "u", "p")
        WebDavTargets.open(place, "Cloud", timeoutSeconds = 2) shouldBe WebDavCheck.OnThisPhone
        server.requests.size shouldBe 0
    }

    @Test
    fun `marker parsing is strict`() {
        WebDavTargets.parseMarker("0123456789abcdef0123456789abcdef\n".toByteArray()) shouldBe
            "0123456789abcdef0123456789abcdef"
        WebDavTargets.parseMarker("0123456789ABCDEF0123456789ABCDEF".toByteArray()) shouldBe null
        WebDavTargets.parseMarker(ByteArray(65) { '0'.code.toByte() }) shouldBe null
        WebDavTargets.parseMarker("x".toByteArray()) shouldBe null
    }
}
