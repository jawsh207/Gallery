package app.roll.gallery.recognition

import android.graphics.Bitmap

/**
 * Reads the text in a photo, on the phone. [Recognizers] opens one.
 */
interface TextReader : AutoCloseable {
    /** The text found in [bitmap], lines in reading order separated by newlines; empty if none. */
    fun read(bitmap: Bitmap): String
}
