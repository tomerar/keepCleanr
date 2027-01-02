// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.backup.smb

import io.github.tomerar.keepclear.backup.net.HostRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** PR H5: the network form's port, domain and folder fields (table-driven, positive and negative). */
class SmbFieldsTest {
    @Test
    fun `port - empty is 445, otherwise 1 to 65535 in digits only`() {
        mapOf("" to 445, " " to 445, "445" to 445, "1" to 1, "65535" to 65535, " 139 " to 139).forEach { (t, p) ->
            assertEquals(t, p, SmbFields.port(t))
        }
        listOf("0", "65536", "-1", "+445", "44 5", "4e2", "0x1bd", "١٢٣", "999999", "445.0").forEach {
            assertNull(it, SmbFields.port(it))
        }
    }

    @Test
    fun `domain - optional, a plain name only`() {
        listOf("", "WORKGROUP", "home.lan", "my-domain", "CORP_1", "a").forEach {
            assertTrue(it, SmbFields.isDomain(it))
        }
        listOf("a..b", ".lan", "lan.", "-x", "a b", "dom\\user", "user@dom", "a/b", "a:b", "x\u0001", "דומיין")
            .forEach { assertFalse(it, SmbFields.isDomain(it)) }
    }

    @Test
    fun `address - a shared folder's address is split into the fields (S13c)`() {
        fun a(host: String, share: String = "", folder: String = "", port: String = "") =
            SmbFields.Address(host, share, folder, port)
        mapOf(
            "\\\\my-pc\\Photos" to a("my-pc", "Photos"),
            "  \"\\\\my-pc\\My Photos\\Phone\"  " to a("my-pc", "My Photos", "Phone"),
            "//192.168.1.20/Photos/" to a("192.168.1.20", "Photos"),
            "smb://nas/photos/a/b" to a("nas", "photos", "a/b"),
            "SMB://nas:4455/my%20photos+1" to a("nas", "my photos+1", port = "4455"),
            "smb://nas" to a("nas"),
            "smb://nas/%D7%AA%D7%9E%D7%95%D7%A0%D7%95%D7%AA" to a("nas", "תמונות"),
            // Windows writes a percent sign as it is.
            "\\\\nas\\100%25" to a("nas", "100%25"),
        ).forEach { (typed, parts) -> assertEquals(typed, parts, SmbFields.address(typed)) }
        // A plain name stays one, and a name or password in the address is never taken from it.
        listOf(
            "",
            "nas",
            "192.168.1.20",
            "nas/photos",
            "C:\\Photos",
            "https://nas/x",
            "smb://",
            "\\\\",
            "smb://me:pw@nas/x",
        )
            .forEach { assertNull(it, SmbFields.address(it)) }
        // What was split off still has to pass the fields' own rules.
        assertNull(SmbFields.folder(SmbFields.address("smb://nas/photos/%2E%2E/up")!!.folder))
        assertFalse(SmbPaths.isSafeSegment(SmbFields.address("smb://nas/a%2Fb")!!.share))
    }

    @Test
    fun `folder - inside the share only, made plain`() {
        mapOf(
            "" to "",
            "  " to "",
            "Backups" to "Backups",
            "Backups/Phone" to "Backups/Phone",
            "Backups/Phone/" to "Backups/Phone",
            "גיבוי/טלפון" to "גיבוי/טלפון",
            "a..b" to "a..b",
        ).forEach { (t, f) -> assertEquals(t, f, SmbFields.folder(t)) }
        listOf(
            "/abs",
            "\\\\server\\share",
            "\\x",
            "a\\b",
            "..",
            "../up",
            "a/../b",
            "a/./b",
            "a//b",
            "C:/x",
            "a:b",
            "x/\u0001",
        )
            .forEach { assertNull(it, SmbFields.folder(it)) }
    }

    @Test
    fun `the location refuses a domain the form refuses, and stays network-only`() {
        listOf("dom\\user", "a b", "a..b").forEach { d ->
            try {
                SmbLocation("nas", "photos", user = "me", domain = d)
                fail("accepted domain $d")
            } catch (_: IllegalArgumentException) {
            }
        }
        val l = SmbLocation("nas", "photos", folder = "Backups/Phone", domain = "HOME", port = 4455)
        assertEquals(HostRule.NetworkOnly, l.hosts)
    }
}
