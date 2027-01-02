// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import io.github.tomerar.keepclear.core.common.Bidi
import io.github.tomerar.keepclear.engine.classify.Download
import io.github.tomerar.keepclear.engine.classify.DownloadState
import io.github.tomerar.keepclear.engine.classify.FileType
import java.text.Normalizer
import java.util.Locale

/** S11b: which downloads are shown. [NEW] is the default and never holds a file that was there before (U2). */
internal enum class DownloadsView {
    NEW,
    ALL,
    LATER,
    ;

    fun holds(download: Download): Boolean = when (this) {
        NEW -> download.state.waits
        ALL -> true
        LATER -> download.state == DownloadState.LATER
    }
}

internal enum class DownloadsSort(val order: Comparator<Download>) {
    NEWEST(compareByDescending<Download> { it.item.item.mtimeMillis }.thenBy { it.path }),
    LARGEST(compareByDescending<Download> { it.item.item.size }.thenBy { it.path }),
}

/**
 * S11b: what the Downloads list shows, and in which order. Pure logic, tested with tables. It never selects anything,
 * and what a search was for is kept only while the screen is open: not in the history, not in a log.
 */
internal data class DownloadsFilter(
    val view: DownloadsView = DownloadsView.NEW,
    val type: FileType? = null,
    val large: Boolean = false,
    val sort: DownloadsSort = DownloadsSort.NEWEST,
    val query: String = "",
) {
    /** Something of the chosen view is hidden. */
    val narrowed: Boolean get() = type != null || large || query.isNotBlank()

    /** The whole chosen view, in the same order. */
    fun widened(): DownloadsFilter = DownloadsFilter(view = view, sort = sort)

    fun apply(all: List<Download>): List<Download> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        return all.filter { d ->
            view.holds(d) && (type == null || d.type == type) && (!large || d.large) &&
                (words.isEmpty() || plain(d.path.substringAfterLast('/')).let { name -> words.all { it in name } })
        }.sortedWith(sort.order)
    }

    companion object {
        /** The types the chosen view has files of, and the chosen type, so that it can always be taken off again. */
        fun types(all: List<Download>, filter: DownloadsFilter): List<FileType> {
            val present = all.filter { filter.view.holds(it) }.mapTo(HashSet()) { it.type }
            return TYPES.filter { it in present || it == filter.type }
        }

        /** What people download and forget comes first. */
        private val TYPES = listOf(FileType.INSTALLERS, FileType.ARCHIVES, FileType.DOCUMENTS) +
            (FileType.entries - setOf(FileType.INSTALLERS, FileType.ARCHIVES, FileType.DOCUMENTS))

        /** A name as it is compared: one form for accents and Hebrew points, no direction marks, no case. */
        private fun plain(text: String): String =
            Normalizer.normalize(Bidi.strip(text), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .replace(WHITESPACE, " ").trim()

        private val WHITESPACE = Regex("\\s+")

        /** Kept while the screen is in the stack, also when the phone is turned. */
        val saver: Saver<DownloadsFilter, Any> = listSaver(
            save = { listOf(it.view.name, it.type?.name.orEmpty(), it.large, it.sort.name, it.query) },
            restore = { saved ->
                DownloadsFilter(
                    view = DownloadsView.valueOf(saved[0] as String),
                    type = FileType.entries.firstOrNull { it.name == saved[1] },
                    large = saved[2] as Boolean,
                    sort = DownloadsSort.valueOf(saved[3] as String),
                    query = saved[4] as String,
                )
            },
        )
    }
}

/**
 * S11b: a long name is shortened in the middle, so that its beginning and its ending (what kind of file it is) are
 * both on the screen whatever the width, the font size and the direction. TalkBack and the file's own screen have the
 * whole name.
 */
internal object ShortName {
    private const val HEAD = 30
    private const val TAIL = 16
    private const val MAX = HEAD + TAIL + 1

    /** The short name's beginning and ending; the ending is empty when [name] is short enough to show whole. */
    private fun parts(name: String): Pair<String, String> {
        val clean = Bidi.strip(name)
        val length = clean.codePointCount(0, clean.length)
        if (length <= MAX) return clean to ""
        val head = clean.substring(0, clean.offsetByCodePoints(0, HEAD)).trimEnd()
        return head to clean.substring(clean.offsetByCodePoints(clean.length, -TAIL)).trimStart()
    }

    fun of(name: String): String = parts(name).let { (head, tail) -> if (tail.isEmpty()) head else "$head…$tail" }

    /** [of] for a line of any language: the ending is a piece of its own, so its words and its dot stay in order. */
    fun display(name: String): String {
        val (head, tail) = parts(name)
        return if (tail.isEmpty()) Bidi.fileName(head) else "$FSI$head…${Bidi.fileName(tail)}$PDI"
    }

    private const val FSI = '\u2068'
    private const val PDI = '\u2069'
}
