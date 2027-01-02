package app.roll.gallery.data

import android.content.Context
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.time.ZoneId

/**
 * The dates inside photos that Android gives none for. Many cameras leave the time zone out, and
 * Android then works it out from when the file last changed, or gives up: copied to a new phone,
 * the photo would show under the day it was copied. So Gallery reads those itself, taking the
 * time to be the phone's own. Opening a file takes a few milliseconds, so what was read is kept,
 * in a small file left out of backups (another phone numbers its photos differently).
 */
object PhotoDates {
    // By photo id: when the file last changed, and the date inside it, 0 if there's none.
    private var found: HashMap<Long, Pair<Long, Long>>? = null

    // Files that couldn't be opened, which may only be so for now. Tried again next time Gallery starts.
    private val failed = HashSet<Pair<Long, Long>>()

    /** The date read in photo [id] as it was when it changed at [modifiedAt]; null if it has none or hasn't been read. */
    @Synchronized
    fun known(context: Context, id: Long, modifiedAt: Long): Long? =
        entries(context)[id]?.takeIf { it.first == modifiedAt }?.second?.takeIf { it > 0 }

    /** Which of [items] still have to be looked at. */
    @Synchronized
    fun unread(context: Context, items: List<Media>): List<Media> {
        val entries = entries(context)
        return items.filter { mayHoldDate(it) && entries[it.id]?.first != it.modifiedAt && (it.id to it.modifiedAt) !in failed }
    }

    /** Looks for the date in each of [items], from storage. Returns whether any had one. */
    fun read(context: Context, items: List<Media>, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        var any = false
        for (item in items) {
            val date = runCatching {
                requireNotNull(context.contentResolver.openFileDescriptor(item.uri, "r")).use { file ->
                    val exif = ExifInterface(file.fileDescriptor)
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?.let { exifMillis(it, exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL), zone) } ?: 0L
                }
            }.getOrNull()
            synchronized(this) {
                if (date == null) failed += item.id to item.modifiedAt else entries(context)[item.id] = item.modifiedAt to date
            }
            if (date != null && date > 0) any = true
        }
        return any
    }

    /** Keeps what's been read for next time, except for photos not in [ids], which are gone. */
    @Synchronized
    fun save(context: Context, ids: Set<Long>) {
        val entries = entries(context)
        entries.keys.retainAll(ids)
        runCatching {
            val temp = File(file(context).path + ".new")
            temp.writeText(entries.entries.joinToString("") { (id, v) -> "$id\t${v.first}\t${v.second}\n" })
            temp.renameTo(file(context))
        }
    }

    private fun entries(context: Context): HashMap<Long, Pair<Long, Long>> = found ?: HashMap<Long, Pair<Long, Long>>().also { read ->
        runCatching {
            file(context).takeIf { it.exists() }?.forEachLine { line ->
                val numbers = line.split('\t').mapNotNull { it.toLongOrNull() }
                if (numbers.size == 3) read[numbers[0]] = numbers[1] to numbers[2]
            }
        }
        found = read
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, "photo_dates.tsv")
}

/** Whether [media] is a photo of a kind that can hold a date, and its own isn't known from elsewhere. */
fun mayHoldDate(media: Media): Boolean =
    !media.isVideo && !media.timeKnown && media.mimeType !in setOf("image/png", "image/gif", "image/bmp", "image/x-ms-bmp", "image/svg+xml")
