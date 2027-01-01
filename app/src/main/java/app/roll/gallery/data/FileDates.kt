package app.roll.gallery.data

import androidx.exifinterface.media.ExifInterface
import java.io.File
import android.content.Context
import android.content.ContentResolver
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
 * Makes a file Gallery just wrote ([target], inserted as pending) visible to other apps, then
 * sets when it was taken to [takenAt] again. Android looks the finished file over when it stops
 * being pending and, finding no date inside it, would otherwise date it to now, so a photo
 * moved out of the Locked folder or copied to an album would jump to Today.
 */
fun ContentResolver.publish(target: Uri, takenAt: Long) {
    update(target, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
    runCatching { update(target, ContentValues().apply { put(MediaColumns.DATE_TAKEN, takenAt) }, null, null) }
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

/**
 * Changes when [media] was taken to [millis]: written into the photo's own date fields where
 * its format allows (JPEG, PNG and WebP), so it moves with the file, and into the media store
 * for every kind. Needs write access to the file (a write request, or Media management).
 * Writing the date rewrites the whole photo, so it's done on a copy that then replaces the
 * original safely (see [EditBackups]), and only when Android gives Gallery all of it: otherwise
 * the location would be lost. Returns true if the new date was taken. When the photo could have
 * held it but couldn't be rewritten (a full phone, say), that's a failure: the media store alone
 * would go back to the old date the next time Android looks the photo over.
 */
fun Context.setTakenAt(media: Media, millis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (!media.isVideo && media.mimeType in setOf("image/jpeg", "image/png", "image/webp")) {
        if (wholeUri(media) == null) return false
        val copy = File(File(cacheDir, "saving").apply { mkdirs() }, "date-${System.nanoTime()}")
        try {
            val ready = runCatching {
                openOriginal(media).use { input -> copy.writeSynced { input.copyTo(it) } }
                // Writing the date takes another copy while it's done, and the original is kept
                // aside while it's replaced. Without the room, it mustn't pass for a photo that
                // can't hold a date.
                check(cacheDir.usableSpace > copy.length() * 3) { "not enough room" }
            }.isSuccess
            if (!ready) return false
            // If this photo can't hold a date, the media store still takes it below.
            val dated = runCatching {
                val size = copy.inputStream().use { pictureSize(it) }
                writeDate(copy, millis, zone)
                check(copy.inputStream().use { pictureSize(it) } == size) { "the photo doesn't read back" }
            }.isSuccess
            if (dated && runCatching { EditBackups(this).replace(media, copy) }.isFailure) return false
        } finally {
            copy.delete()
        }
    }
    return runCatching {
        contentResolver.update(media.uri, ContentValues().apply { put(MediaColumns.DATE_TAKEN, millis) }, null, null) == 1
    }.getOrDefault(false)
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
