package app.roll.gallery.data

import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore.MediaColumns
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

// A date, maybe followed by a time, as cameras and apps write them into file names:
// IMG_20240512_143000.jpg, PXL_20240512_143000123.jpg, Screenshot_2024-05-12-14-30-00.png,
// IMG-20240512-WA0001.jpg, signal-2024-05-12-143000.jpg. Not part of a longer number.
private val NAME_DATE = Regex(
    "(?<!\\d)((?:19|20)\\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\\d|3[01])" +
        "(?:[-_ T.]?([01]\\d|2[0-3])[-_.:]?([0-5]\\d)[-_.:]?([0-5]\\d))?",
)

// Milliseconds since 1970, as some apps name their files (1715524200000.jpg).
private val NAME_MILLIS = Regex("(?<!\\d)(1\\d{12})(?!\\d)")

/**
 * When a photo was taken, worked out from its file [name] in milliseconds since 1970, or null if
 * the name holds no believable date. Used when the photo itself carries no date (Android reads
 * the camera's date from the file when there is one). Dates and times in names are local, so
 * [zone] is the phone's time zone; a date with no time counts as the start of that day. Dates
 * before 1990 or after [now] (with a day's leeway) are ignored as unlikely.
 */
fun dateFromName(name: String, zone: ZoneId, now: Long = System.currentTimeMillis()): Long? {
    val earliest = LocalDate.of(1990, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
    val latest = now + 24 * 60 * 60 * 1000L
    fun believable(millis: Long) = millis in earliest..latest
    NAME_MILLIS.find(name)?.groupValues?.get(1)?.toLong()?.takeIf(::believable)?.let { return it }
    for (match in NAME_DATE.findAll(name)) {
        val g = match.groupValues
        val millis = runCatching {
            val date = LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())
            val time = if (g[4].isNotEmpty()) {
                LocalDateTime.of(date.year, date.month, date.dayOfMonth, g[4].toInt(), g[5].toInt(), g[6].toInt())
            } else {
                date.atStartOfDay()
            }
            time.atZone(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: continue
        if (believable(millis)) return millis
    }
    return null
}

/**
 * Makes a file Gallery just wrote ([target], inserted as pending) visible to other apps, from
 * [takenAt]. Android goes by the date inside a file and ignores one it's only told, so for a file
 * with none (a GIF, a saved picture) what counts is when the file itself last changed (see
 * [MediaStoreSource.load]). That's set here: otherwise a photo moved out of the Locked folder or
 * copied to an album would jump to Today.
 */
fun Context.publish(target: Uri, takenAt: Long) {
    // Before it's made visible, as that's when Android looks it over.
    runCatching { fileAt(target)?.setLastModified(takenAt) }
    contentResolver.update(target, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
}

/** The file behind [uri], one of Gallery's own, even while it's pending. */
private fun Context.fileAt(uri: Uri): File? {
    val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
    return contentResolver.query(uri, arrayOf(MediaColumns.DATA), args, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.let(::File) else null
    }
}

/**
 * [millis] as a photo's EXIF date and time ("2024:05:12 14:30:00") and time-zone offset
 * ("-04:00"), in [zone], for writing a corrected date into the photo itself.
 */
fun exifDateTime(millis: Long, zone: ZoneId): Pair<String, String> {
    val time = java.time.Instant.ofEpochMilli(millis).atZone(zone)
    val date = "%04d:%02d:%02d %02d:%02d:%02d".format(time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second)
    val seconds = time.offset.totalSeconds
    val sign = if (seconds < 0) "-" else "+"
    val offset = "%s%02d:%02d".format(sign, kotlin.math.abs(seconds) / 3600, kotlin.math.abs(seconds) % 3600 / 60)
    return date to offset
}

/** The kinds of photo Gallery can write a date into. */
private val DATED_PHOTOS = setOf("image/jpeg", "image/png", "image/webp")

/** The kinds of video with a place for when they were filmed: MP4 and the formats built like it. */
private val DATED_VIDEOS = setOf("video/mp4", "video/quicktime", "video/3gpp", "video/3gpp2", "video/x-m4v")

/** Whether Gallery can change the date inside a file of [mimeType] (see [setTakenAt]). */
fun canSetDate(mimeType: String): Boolean = mimeType in DATED_PHOTOS || mimeType in DATED_VIDEOS

/**
 * Changes when [media] was taken to [millis], inside the file, which is what Android goes by: a
 * date it's only told is ignored. So it works only for the kinds in [canSetDate]. Needs write access to the file (a write request, or Media
 * management). In a video a few bytes are changed where they are (see [setVideoDate]). In a photo
 * it means rewriting all of it, so it's done on a copy that then replaces the original safely (see
 * [EditBackups]), and only when Android gives Gallery all of it: otherwise the location would be
 * lost. Returns whether the date was changed.
 */
fun Context.setTakenAt(media: Media, millis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (media.isVideo) {
        return runCatching {
            requireNotNull(contentResolver.openFileDescriptor(media.uri, "rw")).use { setVideoDate(it.fileDescriptor, millis) }
        }.getOrDefault(false)
    }
    if (media.mimeType !in DATED_PHOTOS || wholeUri(media) == null) return false
    val copy = File(File(cacheDir, "saving").apply { mkdirs() }, "date-${System.nanoTime()}")
    return try {
        runCatching {
            openOriginal(media).use { input -> copy.writeSynced { input.copyTo(it) } }
            val size = copy.inputStream().use { pictureSize(it) }
            writeDate(copy, millis, zone)
            check(copy.inputStream().use { pictureSize(it) } == size) { "the photo doesn't read back" }
            EditBackups(this).replace(media, copy)
        }.isSuccess
    } finally {
        copy.delete()
    }
}

/** Sets when the photo in [file] was taken, in its own date fields. */
private fun writeDate(file: File, millis: Long, zone: ZoneId) {
    val exif = ExifInterface(file)
    val (date, offset) = exifDateTime(millis, zone)
    for (tag in listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_DATETIME)) {
        exif.setAttribute(tag, date)
    }
    for (tag in listOf(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME)) {
        exif.setAttribute(tag, offset)
    }
    // The fractions of a second belonged to the old time.
    for (tag in listOf(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME)) {
        exif.setAttribute(tag, null)
    }
    exif.saveAttributes()
}
