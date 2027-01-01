package app.roll.gallery.data

import android.graphics.BitmapFactory
import java.io.File
import java.io.InputStream
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.exifinterface.media.ExifInterface
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns [Edits] into pixels and files: a small preview for the editor, and the full-size result
 * when saving, either over the original or as a new copy beside it.
 */
class EditRenderer(private val context: Context) {
    private val resolver = context.contentResolver

    /** [media] decoded upright (its orientation tag applied) with its longer side at most [maxSide] pixels. */
    fun decode(media: Media, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(resolver, media.uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Software pixels: they're drawn into a new bitmap, which hardware bitmaps can't be.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxSide) {
                val scale = maxSide.toFloat() / longest
                decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
            }
        }
    }

    /**
     * Every edit applied to [bitmap]: highlights, shadows and sharpening, turn and flip, crop,
     * colour, then the vignette and markup on top. With [consume], [bitmap] and each step's
     * result are freed as soon as the next is made: at full size each can be 200 MB.
     */
    fun apply(bitmap: Bitmap, edits: Edits, consume: Boolean = false): Bitmap {
        fun step(from: Bitmap, work: (Bitmap) -> Bitmap): Bitmap = work(from).also { if (consume && it !== from) from.recycle() }
        val toned = step(bitmap) { applyTones(it, edits.adjustments) }
        val upright = step(toned) { turnBitmap(it, edits.quarterTurns, edits.flipped) }
        val turned = step(upright) { straightenBitmap(it, edits.straighten) }
        val c = edits.crop
        val x = (c.left * turned.width).roundToInt().coerceIn(0, turned.width - 1)
        val y = (c.top * turned.height).roundToInt().coerceIn(0, turned.height - 1)
        val w = ((c.right - c.left) * turned.width).roundToInt().coerceIn(1, turned.width - x)
        val h = ((c.bottom - c.top) * turned.height).roundToInt().coerceIn(1, turned.height - y)
        val cropped = step(turned) { if (c.isFull) it else Bitmap.createBitmap(it, x, y, w, h) }
        val matrix = colorMatrix(edits)
        val overlays = edits.adjustments.vignette > 0f || edits.markup.isNotEmpty()
        if (matrix.contentEquals(IDENTITY_MATRIX) && !overlays) return cropped
        return step(cropped) { finish(it, edits, matrix) }
    }

    /** [cropped] recoloured by [matrix], with the vignette and markup drawn on top. */
    private fun finish(cropped: Bitmap, edits: Edits, matrix: FloatArray): Bitmap {
        val out = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            if (!matrix.contentEquals(IDENTITY_MATRIX)) colorFilter = ColorMatrixColorFilter(matrix)
        }
        val canvas = Canvas(out)
        canvas.drawBitmap(cropped, 0f, 0f, paint)
        drawVignette(canvas, out.width, out.height, edits.adjustments.vignette)
        drawMarkup(canvas, edits.markup, out.width, out.height)
        return out
    }

    /**
     * Whether saving over [media] would keep everything in it that an edit should keep. Besides
     * the formats [canOverwrite] accepts, this rules out photos that would lose something for
     * good: a motion photo's video, the detail of one bigger than [MAX_SAVE_SIDE], and the
     * location of one Android won't let Gallery read whole. Those are saved as a copy instead.
     */
    fun canReplace(media: Media): Boolean {
        if (!canOverwrite(media.mimeType) || context.wholeUri(media) == null) return false
        val size = runCatching { resolver.openInputStream(media.uri)?.use { boundsOf(it) } }.getOrNull() ?: return false
        return max(size.first, size.second) in 1..MAX_SAVE_SIDE && readMotionVideo(resolver, media) == null
    }

    /**
     * Saves [edits] of [media] at full size (up to [MAX_SAVE_SIDE] pixels). Over the original
     * when [asCopy] is false (the caller must already have write access, and [canReplace] must
     * allow it); otherwise as a new "-edited" file in the same album, or in Pictures/Edited when
     * Android won't put photos in that album's folder. The result is written to a file of
     * Gallery's own and checked before the photo library is touched, and the original is backed up
     * while it's replaced (see [EditBackups]). The camera details, location and dates are carried
     * over. Returns where it was saved, or null if it failed.
     */
    fun save(media: Media, edits: Edits, asCopy: Boolean): Uri? = runCatching {
        val format = outputFormat(media.mimeType)
        val work = File(context.cacheDir, "saving").apply { mkdirs() }
        val plain = File(work, "${System.nanoTime()}.${format.extension}")
        val tagged = File(work, "tagged-${plain.name}")
        try {
            val result = apply(decode(media, MAX_SAVE_SIDE), edits, consume = true)
            val size = result.width to result.height
            plain.writeSynced { out -> check(result.compress(format.compress, 95, out)) }
            result.recycle()
            checkReadable(plain, size)
            val withDetails = runCatching {
                plain.copyTo(tagged, overwrite = true)
                copyExif(context.openOriginal(media).use { ExifInterface(it) }, tagged)
                checkReadable(tagged, size)
            }
            // A copy without its details is better than none, but the only copy must keep them.
            if (!asCopy) withDetails.getOrThrow()
            val finished = if (withDetails.isSuccess) tagged else plain
            if (asCopy) saveCopy(media, finished, format) else replace(media, finished)
        } finally {
            plain.delete()
            tagged.delete()
        }
    }.getOrNull()

    private fun saveCopy(media: Media, finished: File, format: Output): Uri {
        val folder = if (canHold(media.path, isVideo = false)) media.path else EDITED_FOLDER
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, editedName(media.fileName, format.extension))
            put(MediaColumns.MIME_TYPE, format.mimeType)
            put(MediaColumns.RELATIVE_PATH, folder)
            put(MediaColumns.DATE_TAKEN, media.takenAt)
            put(MediaColumns.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("insert refused")
        try {
            requireNotNull(resolver.openOutputStream(target, "w")).use { out -> finished.inputStream().use { it.copyTo(out) } }
            // Sets the date again too, or a photo with none inside it would jump to today.
            resolver.publish(target, media.takenAt)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw e
        }
        return target
    }

    private fun replace(media: Media, finished: File): Uri {
        EditBackups(context).replace(media, finished)
        if (media.path.isNotEmpty()) {
            // Has Android look the file over now, so its change time and size update at
            // once and the new version shows straight away.
            val file = File(android.os.Environment.getExternalStorageDirectory(), media.path + media.fileName)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        }
        return media.uri
    }

    /** Copies the dates, camera details and location to the saved [file]; the pixels are now upright, so orientation is reset. */
    private fun copyExif(source: ExifInterface, file: File) {
        val kept = KEPT_TAGS.mapNotNull { tag -> source.getAttribute(tag)?.let { tag to it } }
        if (kept.isEmpty()) return
        val exif = ExifInterface(file)
        for ((tag, value) in kept) exif.setAttribute(tag, value)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.saveAttributes()
    }

    /** Throws unless [file] reads back as a picture of [size], before anything is replaced with it. */
    private fun checkReadable(file: File, size: Pair<Int, Int>) =
        check(file.inputStream().use { boundsOf(it) } == size) { "the saved file doesn't read back" }

    /** The width and height of the picture in [input], read without decoding it. */
    private fun boundsOf(input: InputStream): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(input, null, options)
        return options.outWidth to options.outHeight
    }

    /** How a saved photo is written. */
    private data class Output(val compress: Bitmap.CompressFormat, val mimeType: String, val extension: String)

    /** PNG and WebP stay as they are; everything else is saved as JPEG. */
    private fun outputFormat(mimeType: String): Output = when (mimeType.lowercase()) {
        "image/png" -> Output(Bitmap.CompressFormat.PNG, "image/png", "png")
        "image/webp" -> Output(Bitmap.CompressFormat.WEBP_LOSSY, "image/webp", "webp")
        else -> Output(Bitmap.CompressFormat.JPEG, "image/jpeg", "jpg")
    }

    private companion object {
        const val MAX_SAVE_SIDE = 8192
        const val EDITED_FOLDER = "Pictures/Edited/"
        val KEPT_TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_USER_COMMENT, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF, ExifInterface.TAG_GPS_SPEED,
            ExifInterface.TAG_GPS_SPEED_REF,
        )
    }
}

/**
 * Whether an edited photo can be saved over the original: only for JPEG, PNG and WebP, the
 * formats Android can write back. Others (HEIC, AVIF, GIF…) are saved as a JPEG copy instead.
 */
fun canOverwrite(mimeType: String): Boolean = mimeType.lowercase() in setOf("image/jpeg", "image/png", "image/webp")

/** The name for an edited copy: "IMG_1234.jpg" becomes "IMG_1234-edited.jpg" (with [extension]). */
fun editedName(fileName: String, extension: String): String {
    val base = fileName.substringBeforeLast('.', fileName).ifBlank { "photo" }
    return "$base-edited.$extension"
}

/**
 * [bitmap] tilted [degrees] clockwise about its centre and enlarged by [straightenScale], in a
 * bitmap the same size, so the edges stay filled.
 */
fun straightenBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
    if (degrees == 0f) return bitmap
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    val scale = straightenScale(w, h, degrees)
    val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    Canvas(out).apply {
        rotate(degrees, w / 2, h / 2)
        scale(scale, scale, w / 2, h / 2)
        drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return out
}

/** [bitmap] turned [quarterTurns] times clockwise and, when [flipped], mirrored left to right. */
fun turnBitmap(bitmap: Bitmap, quarterTurns: Int, flipped: Boolean): Bitmap {
    val turns = ((quarterTurns % 4) + 4) % 4
    if (turns == 0 && !flipped) return bitmap
    val matrix = Matrix().apply {
        postRotate(90f * turns)
        if (flipped) postScale(-1f, 1f)
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}
