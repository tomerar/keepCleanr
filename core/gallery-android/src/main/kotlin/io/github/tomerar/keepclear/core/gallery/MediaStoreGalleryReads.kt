// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.gallery

import android.content.Context
import io.github.tomerar.keepclear.core.storage.KPath
import io.github.tomerar.keepclear.core.storage.Stat

/**
 * The one adapter binding the coordinator's read ports to the guarded MediaStore still read (C210, C204). The read
 * chooses the PNG or JPEG decoder from the content signature, so the item's name or MIME type is never trusted here;
 * its explicit unsupported reasons map one to one to [UnsupportedImage], and any other refusal is
 * [GalleryRead.Unavailable]. Public only so the app can compose it ([of]); its parts stay internal (G4a, C220).
 */
class MediaStoreGalleryReads internal constructor(
    private val observation: MediaStoreObservation,
    private val guarded: GuardedMediaStillRead,
) {
    val observer = GallerySourceObserver { item, run, protectedPaths, gate ->
        observation.observe(item, run, protectedPaths) { r, i -> gate.allows(r, i) }
    }

    val reader = GalleryImageReader { item, run, version, protectedPaths, gate ->
        val outcome = guarded.read(item, run, version, protectedPaths) { r, i -> gate.allows(r, i) }
        when (outcome) {
            is GuardedStill.Read -> GalleryRead.Read(outcome.record)
            is GuardedStill.Unsupported -> GalleryRead.Unsupported(unsupported(outcome.reason))
            GuardedStill.Unavailable -> GalleryRead.Unavailable
        }
    }

    companion object {
        /** [stat] looks at a file found by walking folders (never opens it); without it such files stay unread. */
        fun of(context: Context, stat: suspend (KPath) -> Stat? = { null }): MediaStoreGalleryReads {
            val observation = MediaStoreObservation(context, stat)
            return MediaStoreGalleryReads(observation, GuardedMediaStillRead(context.contentResolver, observation))
        }

        internal fun unsupported(reason: StillSkip): UnsupportedImage = when (reason) {
            StillSkip.UNSUPPORTED_FORMAT -> UnsupportedImage.FORMAT
            StillSkip.UNSUPPORTED_VARIANT -> UnsupportedImage.VARIANT
            StillSkip.TOO_LARGE_FILE -> UnsupportedImage.FILE_TOO_LARGE
            StillSkip.TOO_LARGE_IMAGE -> UnsupportedImage.IMAGE_TOO_LARGE
            StillSkip.DAMAGED -> UnsupportedImage.DAMAGED
        }
    }
}
