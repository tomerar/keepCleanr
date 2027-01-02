// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.backup.smb

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * The network between the phone and the test server. [cut] does what leaving the Wi-Fi does: the phone's side ends,
 * and the server isn't told, so it keeps what the phone had open. Until [mend], no new connection goes through either.
 */
internal class CutWire(private val serverPort: Int) : AutoCloseable {
    private val door = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val phoneSide = CopyOnWriteArrayList<Socket>()
    private val serverSide = CopyOnWriteArrayList<Socket>()

    /** Bytes that the phone may still send before the wire is cut; negative: no limit. */
    private val left = AtomicLong(-1)

    val port: Int get() = door.localPort

    init {
        thread(isDaemon = true) {
            while (!door.isClosed) {
                val phone = runCatching { door.accept() }.getOrNull() ?: break
                if (left.get() == CUT) {
                    phone.close()
                    continue
                }
                val server = Socket("127.0.0.1", serverPort)
                phoneSide += phone
                serverSide += server
                pump(phone.getInputStream(), server, fromPhone = true)
                pump(server.getInputStream(), phone, fromPhone = false)
            }
        }
    }

    private fun pump(from: InputStream, to: Socket, fromPhone: Boolean) = thread(isDaemon = true) {
        runCatching {
            val buffer = ByteArray(16_384)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                if (fromPhone && left.get() >= 0 && left.addAndGet(-n.toLong()) < 0) {
                    cut()
                    break
                }
                to.getOutputStream().write(buffer, 0, n)
                to.getOutputStream().flush()
            }
        }
        // The phone's own goodbye reaches the server; a cut wire's doesn't.
        if (fromPhone && left.get() != CUT) runCatching { to.close() }
    }

    fun cutAfter(bytes: Long) = left.set(bytes)

    fun cut() {
        left.set(CUT)
        phoneSide.forEach { runCatching { it.close() } }
        phoneSide.clear()
    }

    /** The phone is back on the Wi-Fi. The old connections stay open on the server's side. */
    fun mend() = left.set(-1)

    /** The server notices at last that the old connections are dead. */
    fun serverNotices() {
        serverSide.forEach { runCatching { it.close() } }
        serverSide.clear()
    }

    override fun close() {
        door.close()
        cut()
        serverNotices()
    }

    private companion object {
        const val CUT = Long.MIN_VALUE / 2
    }
}
