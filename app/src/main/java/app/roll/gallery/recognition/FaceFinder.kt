package app.roll.gallery.recognition

import android.graphics.Bitmap

/**
 * Finds the faces in a photo and fingerprints each, on the phone. [Recognizers]
 * opens one.
 */
interface FaceFinder : AutoCloseable {
    /** The faces in [bitmap], with boxes as fractions of its size; empty if there are none. */
    fun find(bitmap: Bitmap): List<StoredFace>
}
