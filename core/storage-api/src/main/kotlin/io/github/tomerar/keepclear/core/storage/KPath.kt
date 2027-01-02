// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.storage

/**
 * Stable, serializable identity of a storage location (design.md §3.1).
 *
 * Only [Local] has path arithmetic; SAF and MediaStore locations are opaque handles resolved by
 * their gateway.
 */
sealed interface KPath {
    /** Absolute POSIX path, e.g. `/storage/emulated/0/DCIM/Camera/IMG_1.jpg`. No trailing slash. */
    data class Local(val absolute: String) : KPath {
        init {
            require(absolute.startsWith("/")) { "Local path must be absolute: $absolute" }
            require(absolute == "/" || !absolute.endsWith("/")) { "No trailing slash: $absolute" }
            require(!hasDotSegment(absolute)) { "No dot segments: $absolute" }
            require(!absolute.contains("//")) { "No empty segments: $absolute" }
            require(!absolute.contains('\u0000')) { "No NUL: $absolute" }
        }

        val name: String get() = absolute.substringAfterLast('/')

        val parent: Local? get() = when (absolute) {
            "/" -> null
            else -> Local(absolute.substringBeforeLast('/').ifEmpty { "/" })
        }

        /** Child path; [childName] must be a single, valid segment. */
        fun child(childName: String): Local {
            require(isValidName(childName)) { "Invalid name: $childName" }
            return Local(if (absolute == "/") "/$childName" else "$absolute/$childName")
        }

        fun isInside(ancestor: Local): Boolean =
            ancestor.absolute == "/" || absolute.startsWith(ancestor.absolute + "/")

        override fun toString(): String = absolute
    }

    /** A document inside a Storage Access Framework tree grant. */
    data class Saf(val treeUri: String, val documentId: String) : KPath

    /** A MediaStore row. */
    data class Media(val volume: String, val id: Long) : KPath

    companion object {
        /** A single path segment: non-empty, not `.`/`..`, no `/` or NUL, ≤ 255 UTF-8 bytes. */
        fun isValidName(name: String): Boolean =
            name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name &&
                // A char is at most three bytes, so most names needn't be encoded to know.
                (name.length * 3 <= MAX_NAME_BYTES || name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES)

        private const val MAX_NAME_BYTES = 255

        /**
         * Whether a segment of [path] is `.` or `..`. A scan asks this several times for every file on the phone, so
         * it looks at the text in place instead of cutting it into one text per folder (S9).
         */
        private fun hasDotSegment(path: String): Boolean {
            var start = 0
            while (start <= path.length) {
                val end = path.indexOf('/', start).let { if (it < 0) path.length else it }
                val length = end - start
                if (length in 1..2 && path[start] == '.' && path[end - 1] == '.') return true
                start = end + 1
            }
            return false
        }
    }
}
