// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.hash

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Streaming SHA-256 (ADR 0007). Hex output is lowercase, like `sha256sum`. */
object Sha256 {
    private const val BUFFER = 1 shl 20
    private const val SMALLEST_BUFFER = 1L shl 13

    /**
     * [beforeEachRead] runs before every buffer is read (E2): a caller passes a cancellation check, so stopping a
     * job never waits for a whole multi-gigabyte file. It may throw to stop. [size], when known, only keeps a small
     * file from taking a large buffer; whatever it says, [input] is read to its end.
     */
    fun of(input: InputStream, size: Long = Long.MAX_VALUE, beforeEachRead: () -> Unit = {}): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(size.coerceIn(SMALLEST_BUFFER, BUFFER.toLong()).toInt())
        while (true) {
            beforeEachRead()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return digest.digest().toHex()
    }

    fun of(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    /**
     * Copies [input] to [output] and returns the SHA-256 of the bytes copied (single read, MOVE-6). [extra], if
     * given, is fed the same bytes in the same pass (M17: Dropbox's content hash next to the SHA-256).
     * [beforeEachRead] runs before every buffer (E2: the copy loop's cancellation check); it may throw to stop.
     */
    fun copy(
        input: InputStream,
        output: OutputStream,
        extra: StreamingDigest? = null,
        onProgress: (Long) -> Unit = {},
        beforeEachRead: () -> Unit = {},
    ): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        var total = 0L
        while (true) {
            beforeEachRead()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            extra?.update(buffer, 0, n)
            output.write(buffer, 0, n)
            total += n
            onProgress(total)
        }
        return total to digest.digest().toHex()
    }

    fun isValidHex(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
