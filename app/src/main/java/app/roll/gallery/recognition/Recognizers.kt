package app.roll.gallery.recognition

import android.content.Context

/**
 * Opens the models Gallery carries for looking at photos, each on a chosen number of processor
 * cores. The rest of the app asks here and works with the plain interfaces ([TextReader],
 * [FaceFinder], [ImageDescriber], [TextDescriber]), so only this file knows which models are used.
 */
object Recognizers {
    /** A reader for the text in photos, using the bundled PaddleOCR models on [threads] cores. Close it when done. */
    fun textReader(context: Context, threads: Int): TextReader = PaddleTextReader(context, threads)

    /** A face finder using the bundled YuNet and SFace models on [threads] cores. Close it when done. */
    fun faceFinder(context: Context, threads: Int): FaceFinder = YuNetFaceFinder(context, threads)

    /** TinyCLIP's image half, on [threads] cores. Close it when done. */
    fun imageDescriber(context: Context, threads: Int): ImageDescriber = TinyClipImageDescriber(context, threads)

    /** TinyCLIP's text half, for searches. Close it when done. */
    fun textDescriber(context: Context): TextDescriber = TinyClipTextDescriber(context)
}
