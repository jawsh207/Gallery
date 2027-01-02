package app.roll.gallery.data

import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Keeping where and when a video was filmed in an edited copy of it: the encoder writes a new file
 * that doesn't say where, and says it was filmed just now. An MP4 is a row of boxes, each its
 * length, a four-letter name and its contents. The one called "moov" describes the video: the date
 * is in a "mvhd" box inside it, and the location goes in a "udta" box there.
 */

/** Where [media] was filmed, as videos write it ("+40.7128-074.0060/"), or null if it doesn't say or Gallery may not read it. */
fun videoLocation(context: Context, media: Media): String? {
    val whole = context.wholeUri(media) ?: return null
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, whole)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * Writes [location] into the MP4 [file]. The video's own data is found by its distance from the
 * start of the file, so nothing may move: a new "moov" with the location goes at the end, and the
 * old one is then marked as unused space. Returns whether it did; if not, the file is as it was.
 */
fun addVideoLocation(file: File, location: String): Boolean = RandomAccessFile(file, "rw").use { f ->
    val end = f.length()
    val (start, length) = findMoov(f) ?: return false
    if (length > MAX_MOOV) return false
    val moov = ByteArray((length - 8).toInt())
    f.seek(start + 8)
    f.readFully(moov)
    val changed = withLocation(moov, location) ?: return false
    try {
        f.seek(end)
        f.write(box("moov", changed))
        f.fd.sync()
        f.seek(start + 4)
        f.write("free".toByteArray(Charsets.ISO_8859_1))
        true
    } catch (_: Exception) {
        runCatching {
            f.seek(start + 4)
            f.write("moov".toByteArray(Charsets.ISO_8859_1))
            f.setLength(end)
        }
        false
    }
}

/** Writes when it was filmed, [millis] since 1970, into the MP4 [file]; see the other one. */
fun setVideoDate(file: File, millis: Long): Boolean = RandomAccessFile(file, "rw").use { setVideoDate(it.fd, millis) }

/**
 * Writes when it was filmed, [millis] since 1970, into the MP4 open to read and write at [fd],
 * in the place for the time it was made. Android goes by that, and would otherwise take an edited
 * copy for one made today. Only those few bytes change, so nothing else in the video is at risk.
 * Returns whether it did; not every kind of video has such a place.
 */
fun setVideoDate(fd: FileDescriptor, millis: Long): Boolean {
    // Not closed here: whoever opened the file does that.
    val reading = FileInputStream(fd).channel
    fun read(at: Long, count: Int): ByteBuffer? {
        val bytes = ByteBuffer.allocate(count)
        while (bytes.hasRemaining()) if (reading.read(bytes, at + bytes.position()) < 0) return null
        bytes.flip()
        return bytes
    }
    /** Where the contents of the first box called [name] from [from] to [until] are, or null. */
    fun find(name: String, from: Long, until: Long): LongRange? {
        var at = from
        while (at + 8 <= until) {
            val head = read(at, 8) ?: return null
            val short = head.int.toLong() and 0xFFFFFFFFL
            val called = ByteArray(4).also(head::get).toString(Charsets.ISO_8859_1)
            val length = when (short) {
                0L -> until - at
                1L -> read(at + 8, 8)?.long ?: return null
                else -> short
            }
            val start = if (short == 1L) 16 else 8
            if (length < start || length > until - at) return null
            if (called == name) return at + start until at + length
            at += length
        }
        return null
    }
    val moov = find("moov", 0, reading.size()) ?: return false
    val header = find("mvhd", moov.first, moov.last + 1) ?: return false
    val seconds = millis / 1000 + FROM_1904
    // Its version says how long its numbers are; then come when it was made and when it changed.
    val times = when ((read(header.first, 4) ?: return false).int ushr 24) {
        0 -> if (seconds in 0..0xFFFFFFFFL) ByteBuffer.allocate(8).putInt(seconds.toInt()).putInt(seconds.toInt()) else return false
        1 -> ByteBuffer.allocate(16).putLong(seconds).putLong(seconds)
        else -> return false
    }
    if (header.last - header.first < 4 + times.capacity()) return false
    times.flip()
    val writing = FileOutputStream(fd).channel
    while (times.hasRemaining()) writing.write(times, header.first + 4 + times.position())
    fd.sync()
    return true
}

/** Where the "moov" box of [f] starts and how long it is, or null if there isn't a plain one. */
private fun findMoov(f: RandomAccessFile): Pair<Long, Long>? {
    var at = 0L
    var found: Pair<Long, Long>? = null
    while (at + 8 <= f.length()) {
        f.seek(at)
        val short = f.readInt().toLong() and 0xFFFFFFFFL
        val name = ByteArray(4).also(f::readFully).toString(Charsets.ISO_8859_1)
        // A length of 1 means it didn't fit and follows the name; 0 means the rest of the file,
        // after which nothing can be added.
        val length = if (short == 1L) f.readLong() else short
        if (length < 8 || at + length > f.length()) return null
        if (name == "moov") found = if (short == 1L) return null else at to length
        at += length
    }
    return found
}

/** The contents [moov] of a "moov" box with [location] added, or null if it has one already or can't be read. */
private fun withLocation(moov: ByteArray, location: String): ByteArray? {
    val text = location.toByteArray(Charsets.ISO_8859_1)
    val place = box(LOCATION, bytes { it.writeShort(text.size); it.writeShort(NO_LANGUAGE); it.write(text) })
    val out = ByteArrayOutputStream()
    var added = false
    val boxes = splitBoxes(moov) ?: return null
    for ((name, whole) in boxes) {
        if (name == "udta" && !added) {
            val inside = whole.copyOfRange(8, whole.size)
            if (splitBoxes(inside).orEmpty().any { it.first == LOCATION || it.first == "loci" }) return null
            out.write(box("udta", place + inside))
            added = true
        } else {
            out.write(whole)
        }
    }
    if (!added) out.write(box("udta", place))
    return out.toByteArray()
}

/** The boxes in [data] one after another, each its name and all its bytes, or null if they don't add up. */
private fun splitBoxes(data: ByteArray): List<Pair<String, ByteArray>>? {
    val boxes = ArrayList<Pair<String, ByteArray>>()
    var at = 0
    while (at + 8 <= data.size) {
        val length = DataInputStream(data.inputStream(at, 4)).readInt()
        if (length < 8 || length > data.size - at) return null
        boxes += String(data, at + 4, 4, Charsets.ISO_8859_1) to data.copyOfRange(at, at + length)
        at += length
    }
    return boxes
}

/** A box called [name] holding [contents]. */
internal fun box(name: String, contents: ByteArray): ByteArray = bytes {
    it.writeInt(contents.size + 8)
    it.write(name.toByteArray(Charsets.ISO_8859_1))
    it.write(contents)
}

private fun bytes(write: (DataOutputStream) -> Unit): ByteArray =
    ByteArrayOutputStream().also { out -> DataOutputStream(out).use(write) }.toByteArray()

/** Seconds from the start of 1904, which MP4 times count from, to the start of 1970. */
private const val FROM_1904 = 2_082_844_800L

/** The name of the box that holds a location: a copyright sign and "xyz". */
private const val LOCATION = "\u00a9xyz"

/** The language code phones write with it, which means none in particular. */
private const val NO_LANGUAGE = 0x15C7

/** A "moov" this big isn't one Gallery made; it's held in memory, so it's left alone. */
private const val MAX_MOOV = 64L * 1024 * 1024
