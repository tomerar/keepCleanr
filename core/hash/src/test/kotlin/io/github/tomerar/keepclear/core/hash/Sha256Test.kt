// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.hash

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class Sha256Test {
    @Test
    fun `known vectors match sha256sum`() {
        Sha256.of(ByteArray(0)) shouldBe "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        Sha256.of("abc".toByteArray()) shouldBe "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }

    @Test
    fun `stream and copy agree with one-shot hashing`() {
        val data = ByteArray(3_000_001) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val (n, hash) = Sha256.copy(data.inputStream(), out)
        n shouldBe data.size.toLong()
        out.toByteArray().contentEquals(data) shouldBe true
        hash shouldBe Sha256.of(data)
        Sha256.of(data.inputStream()) shouldBe hash
    }

    @Test
    fun `the expected size never changes the answer, right or wrong`() {
        for (length in listOf(0, 1, 8_191, 8_192, 8_193, 100_000, 3_000_000)) {
            val bytes = ByteArray(length) { (it * 31).toByte() }
            for (size in listOf(-1L, 0L, 1L, length.toLong(), length * 2L, Long.MAX_VALUE)) {
                Sha256.of(bytes.inputStream(), size) shouldBe Sha256.of(bytes)
            }
        }
    }

    @Test
    fun `hex validation`() {
        Sha256.isValidHex("a".repeat(64)) shouldBe true
        Sha256.isValidHex("A".repeat(64)) shouldBe false
        Sha256.isValidHex("a".repeat(63)) shouldBe false
    }
}
