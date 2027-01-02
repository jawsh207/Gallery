package app.roll.gallery.data

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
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
 * Whether the file [name] holds a day but no time of day, as messaging apps name photos
 * ("IMG-20240512-WA0001.jpg"). [named] is what [dateFromName] made of it.
 */
fun isOnlyADay(name: String, named: Long, zone: ZoneId): Boolean =
    NAME_MILLIS.find(name) == null && Instant.ofEpochMilli(named).atZone(zone).let { it == it.toLocalDate().atStartOfDay(zone) }

/**
 * When the file [name], last changed at [changed], seems to be from when nothing inside says so:
 * the date in its name, else when it last changed, which also gives the time if the name has only
 * that day. With it, whether that's the exact moment.
 */
fun dateOfFile(name: String, changed: Long, zone: ZoneId): Pair<Long, Boolean> {
    val named = dateFromName(name, zone) ?: return changed to false
    if (!isOnlyADay(name, named, zone)) return named to true
    return (if (dayOf(named, zone) == dayOf(changed, zone)) changed else named) to false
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
 * ("-04:00"), in [zone], for writing a corrected date into the photo itself. Always in plain
 * digits: left to itself, a phone in Arabic or Persian writes its own, which nothing could read.
 */
fun exifDateTime(millis: Long, zone: ZoneId): Pair<String, String> {
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    val date = "%04d:%02d:%02d %02d:%02d:%02d".format(Locale.ROOT, time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second)
    val seconds = time.offset.totalSeconds
    val sign = if (seconds < 0) "-" else "+"
    val offset = "%s%02d:%02d".format(Locale.ROOT, sign, kotlin.math.abs(seconds) / 3600, kotlin.math.abs(seconds) % 3600 / 60)
    return date to offset
}

/**
 * The time-zone offset ("-04:00") that belongs with a photo's own date, [original] as its EXIF has
 * it, when it doesn't say one; null if that date can't be read. Many cameras leave it out, and
 * Android then works it out from when the file last changed, or gives up: a photo saved over would
 * lose its date. It's what puts the date at [takenAt], the moment the photo is shown under, if an
 * offset can; otherwise [zone]'s on that day.
 */
fun missingOffset(original: String, takenAt: Long, zone: ZoneId): String? {
    val local = runCatching { LocalDateTime.parse(original.trim(), EXIF_TIME) }.getOrNull() ?: return null
    // Cameras note the second, so the fraction of one doesn't count.
    val seconds = local.toEpochSecond(ZoneOffset.UTC) - Math.floorDiv(takenAt, 1000L)
    val fits = seconds % (15 * 60) == 0L && kotlin.math.abs(seconds) <= 14 * 60 * 60
    val offset = if (fits) ZoneOffset.ofTotalSeconds(seconds.toInt()) else local.atZone(zone).offset
    return exifDateTime(local.toInstant(offset).toEpochMilli(), offset).second
}

/**
 * A photo's own date, [original] as its EXIF has it, in milliseconds since 1970; null if it can't
 * be read, as from a camera whose clock was never set. Without an [offset] of its own ("-04:00")
 * it's taken to be in [zone].
 */
fun exifMillis(original: String, offset: String?, zone: ZoneId): Long? {
    val local = runCatching { LocalDateTime.parse(original.trim(), EXIF_TIME) }.getOrNull() ?: return null
    val at = offset?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() } ?: zone
    return local.atZone(at).toInstant().toEpochMilli().takeIf { it > 0 }
}

/**
 * When a video was filmed, from its own date as Android reads it ("20240512T143000.000Z"), in
 * milliseconds since 1970; null if it can't be read. One that was never set comes out as 1904, which
 * is where videos count from, so anything before 1970 is no date either.
 */
fun videoDateMillis(date: String): Long? =
    runCatching { LocalDateTime.parse(date.take(15), VIDEO_TIME).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()?.takeIf { it > 0 }

/** How Android writes a video's date and time, always in UTC. */
private val VIDEO_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)

/** How EXIF writes a date and time. */
private val EXIF_TIME = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)

/** The kinds of photo Gallery can write a date into. */
private val DATED_PHOTOS = setOf("image/jpeg", "image/png", "image/webp")

/** The kinds of video with a place for when they were filmed: MP4 and the formats built like it. */
private val DATED_VIDEOS = setOf("video/mp4", "video/quicktime", "video/3gpp", "video/3gpp2", "video/x-m4v")

/** Whether Gallery can change the date inside a file of [mimeType] (see [setTakenAt]). */
fun canSetDate(mimeType: String): Boolean = mimeType in DATED_PHOTOS || mimeType in DATED_VIDEOS

/**
 * Changes when [media] was taken to [millis], inside the file, which is what Android goes by: a
 * date it's only told is ignored. So it works only for the kinds in [canSetDate]. Needs write
 * access to the file (a write request, or Media management). In a video a few bytes are changed
 * where they are (see [setVideoDate]). In a photo it means rewriting all of it, so it's done on a
 * copy that then replaces the original safely (see [EditBackups]), and only when Android gives
 * Gallery all of it: otherwise the location would be lost. Returns whether the date was changed.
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
