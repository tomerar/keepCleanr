// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.saveable.SaverScope
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.engine.classify.DownloadState
import io.github.tomerar.keepclear.engine.classify.FileType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** S11b: what the Downloads list shows, in which order, and how a long name is shortened. */
class DownloadsFilterTest {
    private val all = DownloadsPhone.everyState.review.all

    private fun DownloadsFilter.names() = apply(all).map { it.path.substringAfterLast('/') }

    private val everything = DownloadsFilter(DownloadsView.ALL)

    @Test
    fun `new holds only what waits, and every view has its own files`() {
        val new = DownloadsFilter().apply(all)
        assertTrue(new.isNotEmpty() && new.all { it.state.waits })
        assertEquals(DownloadsPhone.everyState.review.waiting.toSet(), new.toSet())
        assertEquals(listOf(DownloadState.LATER), DownloadsFilter(DownloadsView.LATER).apply(all).map { it.state })
        assertEquals(all.toSet(), everything.apply(all).toSet())
    }

    @Test
    fun `type and size narrow the chosen view, together`() {
        assertEquals(
            listOf("maps-11.140.apk", "game.xapk"),
            DownloadsFilter(type = FileType.INSTALLERS).names(),
        )
        assertEquals(listOf("family-film.mkv"), everything.copy(type = FileType.VIDEOS, large = true).names())
        assertEquals(emptyList<String>(), everything.copy(type = FileType.DOCUMENTS, large = true).names())
        assertEquals(
            "what was there before isn't new",
            emptyList<String>(),
            DownloadsFilter(type = FileType.VIDEOS).names(),
        )
    }

    @Test
    fun `a search finds every word of it, anywhere in the name and in any order`() {
        for ((query, found) in mapOf(
            "APK" to setOf("maps-11.140.apk", "game.xapk"),
            "  pass   BOARD " to setOf("boarding-pass.pdf"),
            "חשבונית" to setOf("חשבונית ינואר.pdf"),
            "ינואר חשבונית" to setOf("חשבונית ינואר.pdf"),
            "q4 סיכום" to setOf("סיכום פגישה - Q4 planning notes and budget (final version 3).pdf"),
            "pass maps" to emptySet(),
            // The folder isn't part of the name, and signs mean themselves.
            "Download" to emptySet(),
            ".*" to emptySet(),
        )) {
            assertEquals(query, found, everything.copy(query = query).names().toSet())
        }
        assertEquals("only spaces is no search", all.size, everything.copy(query = "  ").names().size)
        // Pasted text with direction marks, and accents written in two ways.
        assertEquals(listOf("חשבונית ינואר.pdf"), everything.copy(query = Bidi.isolate("חשבונית")).names())
        val cafe = all.first().let { d ->
            d.copy(item = d.item.copy(item = d.item.item.copy(path = "/storage/emulated/0/Download/cafe\u0301.pdf")))
        }
        assertEquals(1, everything.copy(query = "CAF\u00c9").apply(listOf(cafe)).size)
    }

    @Test
    fun `the order is by date or by size, and always the same`() {
        val byDate = everything.apply(all)
        assertEquals(
            byDate.sortedByDescending { it.item.item.mtimeMillis }.map { it.item.item.mtimeMillis },
            byDate.map { it.item.item.mtimeMillis },
        )
        val bySize = everything.copy(sort = DownloadsSort.LARGEST).apply(all)
        assertEquals(all.map { it.item.item.size }.sortedDescending(), bySize.map { it.item.item.size })
        assertEquals(byDate, everything.apply(all.reversed()))
        assertEquals(bySize, everything.copy(sort = DownloadsSort.LARGEST).apply(all.shuffled(java.util.Random(7))))
    }

    @Test
    fun `only types that are there are offered, and the chosen one stays until it is taken off`() {
        assertEquals(listOf(FileType.DOCUMENTS), DownloadsFilter.types(all, DownloadsFilter(DownloadsView.LATER)))
        assertEquals(
            listOf(FileType.INSTALLERS, FileType.DOCUMENTS),
            DownloadsFilter.types(all, DownloadsFilter(DownloadsView.LATER, type = FileType.INSTALLERS)),
        )
        assertEquals(emptyList<FileType>(), DownloadsFilter.types(emptyList(), DownloadsFilter()))
    }

    @Test
    fun `showing everything keeps the view and the order`() {
        val filter = DownloadsFilter(DownloadsView.ALL, FileType.AUDIO, true, DownloadsSort.LARGEST, "x")
        assertTrue(filter.narrowed)
        assertEquals(DownloadsFilter(DownloadsView.ALL, sort = DownloadsSort.LARGEST), filter.widened())
        assertEquals(false, filter.widened().narrowed)
    }

    @Test
    fun `the filter survives being saved`() {
        val scope = SaverScope { true }
        for (filter in listOf(
            DownloadsFilter(),
            DownloadsFilter(DownloadsView.LATER, FileType.OTHER, true, DownloadsSort.LARGEST, "ינואר a"),
        )) {
            val saved = with(DownloadsFilter.saver) { scope.save(filter) }!!
            assertEquals(filter, DownloadsFilter.saver.restore(saved))
        }
    }

    @Test
    fun `a long name keeps its beginning and its ending, and a short one is whole`() {
        assertEquals("maps-11.140.apk", ShortName.of("maps-11.140.apk"))
        val long = "סיכום פגישה - Q4 planning notes and budget (final version 3).pdf"
        assertEquals(
            "סיכום פגישה - Q4 planning note…(final version 3).pdf".takeLast(16),
            ShortName.of(long).takeLast(16),
        )
        assertTrue(ShortName.of(long).startsWith("סיכום פגישה - Q4"))
        // P11: an ending hidden far to the right, behind spaces, is still on the screen.
        val trick = "invoice.pdf" + " ".repeat(80) + ".apk"
        assertTrue(ShortName.of(trick), ShortName.of(trick).endsWith(".apk"))
        // P11: a direction mark can't turn the name around.
        assertEquals("annfdp.apk", ShortName.of("ann\u202Efdp.apk"))
        // Never half of a character that takes two places.
        val smileys = "\uD83D\uDE00".repeat(60) + ".jpg"
        assertEquals(47, ShortName.of(smileys).let { it.codePointCount(0, it.length) })
        assertEquals(false, ShortName.of(smileys).any { it == '\uFFFD' })
        assertTrue(ShortName.of(smileys).endsWith("\uD83D\uDE00.jpg"))
    }
}
