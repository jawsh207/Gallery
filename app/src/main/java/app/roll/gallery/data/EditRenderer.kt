package app.roll.gallery.data

import kotlin.math.sqrt
import android.graphics.ColorSpace
import java.time.ZoneId
import java.io.File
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
    fun decode(media: Media, maxSide: Int): Bitmap = decode(media) { w, h -> fitScale(w, h, maxSide, longest = maxSide) }

    /** [media] at the size the editor works on: about a screenful, or more of the length of a long screenshot, which would be a blur. */
    fun decodePreview(media: Media): Bitmap = decode(media) { w, h -> fitScale(w, h, PREVIEW_SIDE, longest = PREVIEW_SIDE * 2) }

    /** [media] big enough to fill [width] × [height] once it's cut to that shape, however long and narrow it is. */
    fun decodeToFill(media: Media, width: Float, height: Float): Bitmap =
        decode(media) { w, h -> minOf(maxOf(width / w, height / h) * 1.1f, saveScale(w, h, media.mimeType)) }

    /** [media] at a size to find text and faces in: see [readScale]. */
    fun decodeToRead(media: Media, maxSide: Int): Bitmap = decode(media) { w, h -> readScale(w, h, maxSide) }

    /** [media] decoded upright, shrunk by what [scale] makes of its width and height. */
    private fun decode(media: Media, scale: (Int, Int) -> Float): Bitmap {
        val source = ImageDecoder.createSource(resolver, media.uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Software pixels: they're drawn into a new bitmap, which hardware bitmaps can't be.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val by = scale(info.size.width, info.size.height)
            if (by < 1f) {
                decoder.setTargetSize((info.size.width * by).roundToInt().coerceAtLeast(1), (info.size.height * by).roundToInt().coerceAtLeast(1))
            }
        }
    }

    /**
     * Every edit applied to [bitmap]: highlights, shadows and sharpening, turn and flip, crop,
     * colour, then the vignette and markup on top. With [consume], [bitmap] and each step's
     * result are freed as soon as the next is made: at full size each can be 200 MB.
     */
    fun apply(bitmap: Bitmap, edits: Edits, consume: Boolean = false): Bitmap {
        val photo = bitmap.width to bitmap.height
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
        return step(cropped) { finish(it, edits, matrix, photo) }
    }

    /** [cropped] recoloured by [matrix], with the vignette and markup drawn on top; [photo] is the size it was before editing. */
    private fun finish(cropped: Bitmap, edits: Edits, matrix: FloatArray, photo: Pair<Int, Int>): Bitmap {
        val out = emptyLike(cropped)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            if (!matrix.contentEquals(IDENTITY_MATRIX)) colorFilter = ColorMatrixColorFilter(matrix)
        }
        val canvas = Canvas(out)
        canvas.drawBitmap(cropped, 0f, 0f, paint)
        drawVignette(canvas, out.width, out.height, edits.adjustments.vignette)
        drawMarkup(canvas, edits, photo.first.toFloat(), photo.second.toFloat(), out.width.toFloat(), out.height.toFloat())
        return out
    }

    /**
     * What saving over [media] would lose that an edit should keep. Besides formats other than
     * those [canOverwrite] accepts, it's ruled out for photos that would lose something for good:
     * a motion photo's video, the movement of an animated one, the detail of one too big
     * to save at full size ([saveScale]), and the location of one Android won't let Gallery read whole. Those are
     * saved as a copy instead. An HDR photo only loses its extra brightness, so that's the user's
     * choice.
     */
    fun replacing(media: Media): Replacing {
        if (!canOverwrite(media.mimeType) || context.wholeUri(media) == null) return Replacing.Never
        return runCatching {
            val size = openPhoto(media).use { pictureSize(it) }
            val head = openPhoto(media).use { it.readNBytes(HEAD_BYTES) }
            when {
                size.first <= 0 || size.second <= 0 || saveScale(size.first, size.second, media.mimeType) < 1f -> Replacing.Never
                readMotionVideo(resolver, media) != null || isAnimated(head) -> Replacing.Never
                hasHdr(head) -> Replacing.LosesHdr
                else -> Replacing.Whole
            }
        }.getOrDefault(Replacing.Never)
    }

    private fun openPhoto(media: Media) = requireNotNull(resolver.openInputStream(media.uri)) { "can't open the file" }

    /**
     * Saves [edits] of [media] at full size (or as near as [saveScale] allows). Over the original
     * when [asCopy] is false (the caller must already have write access, and [replacing] must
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
            val result = apply(decode(media) { w, h -> saveScale(w, h, media.mimeType) }, edits, consume = true)
            val size = result.width to result.height
            plain.writeSynced { out -> check(result.compress(format.compress, 95, out)) }
            result.recycle()
            checkReadable(plain, size)
            val withDetails = runCatching {
                plain.copyTo(tagged, overwrite = true)
                copyExif(context.openOriginal(media).use { ExifInterface(it) }, tagged, media)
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
            resolver.writeFile(target, finished)
            context.publish(target, media.takenAt)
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

    /**
     * Copies the dates, camera details and location to the saved [file]; the pixels are now
     * upright, so orientation is reset. A photo with no date inside it gets the one it's shown
     * under ([media]'s), or Android would take the edit's own time and move it to today. So would one
     * whose date has no time zone, which gets that too (see [missingOffset]). One another app handed
     * over may not say when it's from ([Media.timeKnown]): then it gets no date it didn't have, and
     * the phone's own time zone.
     */
    private fun copyExif(source: ExifInterface, file: File, media: Media) {
        val original = source.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        val zone = ZoneId.systemDefault()
        val date = when {
            original == null && media.externalUri != null && !media.timeKnown -> emptyList()
            original == null -> exifDateTime(media.takenAt, zone).let { (time, offset) ->
                listOf(ExifInterface.TAG_DATETIME_ORIGINAL to time, ExifInterface.TAG_OFFSET_TIME_ORIGINAL to offset)
            }
            source.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) != null -> emptyList()
            else -> listOfNotNull(missingOffset(original, if (media.externalUri == null || media.timeKnown) media.takenAt else 0, zone)?.let { ExifInterface.TAG_OFFSET_TIME_ORIGINAL to it })
        }
        val kept = KEPT_TAGS.mapNotNull { tag -> source.getAttribute(tag)?.let { tag to it } } + date
        if (kept.isEmpty()) return
        val exif = ExifInterface(file)
        for ((tag, value) in kept) exif.setAttribute(tag, value)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.saveAttributes()
    }

    /** Throws unless [file] reads back as a picture of [size], before anything is replaced with it. */
    private fun checkReadable(file: File, size: Pair<Int, Int>) =
        check(file.inputStream().use { pictureSize(it) } == size) { "the saved file doesn't read back" }

    /** How a saved photo is written. */
    private data class Output(val compress: Bitmap.CompressFormat, val mimeType: String, val extension: String)

    /** PNG and WebP stay as they are; everything else is saved as JPEG. */
    private fun outputFormat(mimeType: String): Output = when (mimeType.lowercase()) {
        "image/png" -> Output(Bitmap.CompressFormat.PNG, "image/png", "png")
        "image/webp" -> Output(Bitmap.CompressFormat.WEBP_LOSSY, "image/webp", "webp")
        else -> Output(Bitmap.CompressFormat.JPEG, "image/jpeg", "jpg")
    }

    private companion object {
        /** The longer side of what the editor works on. */
        const val PREVIEW_SIDE = 2048

        /** How much of the start of a file is searched for what it holds besides one picture. */
        const val HEAD_BYTES = 256 * 1024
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
 * How much to shrink a [width] × [height] picture, 1 for not at all. One whose longer side is at
 * most [side] stays as it is, and so does a longer one with no more pixels than a 4:3 photo of that
 * size: a scrolling screenshot is very long but not big, and shrunk to [side] its writing couldn't
 * be read. No side ends up longer than [longest].
 */
fun fitScale(width: Int, height: Int, side: Int, longest: Int): Float {
    val long = max(width, height)
    if (long <= side) return 1f
    val room = side.toDouble() * side * 3 / 4
    val byArea = sqrt(room / (width.toDouble() * height))
    return max(side.toDouble() / long, minOf(byArea, longest.toDouble() / long)).coerceAtMost(1.0).toFloat()
}

/**
 * How much a [width] × [height] photo of [mimeType] is shrunk when it's saved, 1 for not at all:
 * past 8192 pixels on a side a photo takes more memory than Android gives an app, unless it's
 * narrow. Nothing longer than Android can draw on is made, or than a WebP can be.
 */
fun saveScale(width: Int, height: Int, mimeType: String): Float =
    fitScale(width, height, side = 8192, longest = if (mimeType.equals("image/webp", ignoreCase = true)) 16_000 else 32_000)

/** Whether a [width] × [height] picture is long and narrow, like a scrolling screenshot or a panorama. */
fun isLong(width: Int, height: Int): Boolean = max(width, height) > 3 * minOf(width, height) && minOf(width, height) > 0

/**
 * How much to shrink a [width] × [height] photo to read the text in it, 1 for not at all: to at most
 * [side] on its longer side, except that a long screenshot keeps enough width for its writing to be
 * read, a piece at a time.
 */
fun readScale(width: Int, height: Int, side: Int): Float =
    if (height > width && isLong(width, height)) minOf(1f, 720f / width, 12_000f / height) else fitScale(width, height, side, longest = side)

/** What saving an edit over a photo would lose: nothing, its HDR, or something that rules it out. */
enum class Replacing { Whole, LosesHdr, Never }

/**
 * Whether the picture that starts with the bytes [head] moves: an animated WebP (a flag in its
 * header) or PNG (an "acTL" part ahead of the picture itself). Editing keeps only one still.
 */
fun isAnimated(head: ByteArray): Boolean {
    fun text(at: Int) = if (at + 4 <= head.size) String(head, at, 4, Charsets.ISO_8859_1) else ""
    if (text(0) == "RIFF" && text(8) == "WEBP") return text(12) == "VP8X" && head.size > 20 && head[20].toInt() and 0x02 != 0
    if (text(1) != "PNG\r") return false
    // Each part of a PNG is its length, its name, that many bytes, and a 4-byte check.
    var at = 8L
    while (at + 8 <= head.size) {
        when (text(at.toInt() + 4)) {
            "acTL" -> return true
            "IDAT" -> return false
        }
        val length = (0 until 4).fold(0L) { sum, i -> sum * 256 + (head[at.toInt() + i].toInt() and 0xff) }
        at += length + 12
    }
    return false
}

/**
 * Whether the photo that starts with the bytes [head] is an Ultra HDR one: an ordinary JPEG that
 * also carries a map of how much brighter to show each part. Its details name one of the two ways
 * of writing that map.
 */
fun hasHdr(head: ByteArray): Boolean = String(head, Charsets.ISO_8859_1).let { "hdrgm:Version" in it || "urn:iso:std:iso:ts:21496" in it }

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
    val out = emptyLike(bitmap)
    Canvas(out).apply {
        rotate(degrees, w / 2, h / 2)
        scale(scale, scale, w / 2, h / 2)
        drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return out
}

/**
 * An empty bitmap the size of [bitmap] and in its colour space. Left to itself Android makes one
 * in sRGB, which can't hold the strongest colours of photos taken in a wider space (Display P3, as
 * many phones use), so drawing into it would dull them for good.
 */
fun emptyLike(bitmap: Bitmap): Bitmap = bitmap.wideSpace()
    ?.let { Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888, true, it) }
    ?: Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)

/** This bitmap's colour space if it isn't plain sRGB and an ordinary 8-bit bitmap can be in it, else null. */
internal fun Bitmap.wideSpace(): ColorSpace? {
    val space = colorSpace ?: return null
    if (config != Bitmap.Config.ARGB_8888 || space == ColorSpace.get(ColorSpace.Named.SRGB)) return null
    return space.takeIf { runCatching { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888, true, it).recycle() }.isSuccess }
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
