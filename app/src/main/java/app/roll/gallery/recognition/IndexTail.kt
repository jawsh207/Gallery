package app.roll.gallery.recognition

import java.io.IOException
import java.io.RandomAccessFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/**
 * Follows one of the index files ([TextIndex], [FaceIndex], [DescriptionIndex]) as the background
 * work adds to it, reading only the lines added since last time. The files grow to tens of
 * megabytes and get a new batch every few seconds during a scan, so reading them from the start
 * each time would cost more than the scan. Not for sharing between threads.
 */
class IndexTail(private val file: File) {
    private var read = 0L
    private var identity: Any? = null

    /**
     * Gives each new whole line to [onLine]. When the file was deleted or replaced (tidied up)
     * since last time, [onRestart] runs first and it's read from the start. Returns whether
     * anything had changed.
     */
    fun follow(onRestart: () -> Unit, onLine: (String) -> Unit): Boolean {
        try {
            return followFile(onRestart, onLine)
        } catch (_: IOException) {
            // Deleted while being read, as when its setting is turned off: the same as having
            // none. If it's only out of reach for now, next time starts from the beginning.
            val changed = read > 0
            identity = null
            read = 0
            onRestart()
            return changed
        }
    }

    private fun followFile(onRestart: () -> Unit, onLine: (String) -> Unit): Boolean {
        val now = runCatching { Files.readAttributes(file.toPath(), BasicFileAttributes::class.java) }.getOrNull()
        val key = now?.fileKey()
        val size = now?.size() ?: 0
        var changed = false
        // Tidying up writes a new file in the old one's place, which has a different key.
        if (key != identity || size < read) {
            changed = read > 0
            identity = key
            read = 0
            onRestart()
        }
        if (now == null || size == read) return changed
        FileInputStream(file).use { input ->
            input.channel.position(read)
            val buffer = ByteArray(1 shl 16)
            val line = ByteArrayOutputStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                var start = 0
                for (i in 0 until n) {
                    if (buffer[i] != '\n'.code.toByte()) continue
                    line.write(buffer, start, i - start)
                    // A last line still being written has no end yet; it's left for next time.
                    read += line.size() + 1
                    onLine(line.toString(Charsets.UTF_8.name()))
                    line.reset()
                    start = i + 1
                    changed = true
                }
                line.write(buffer, start, n - start)
            }
        }
        return changed
    }
}

/**
 * Adds [lines] (whole ones, each with its end) to the end of this index file. If the app was
 * stopped while writing last time, the file ends in part of a line: that's cut off first, so it
 * isn't taken for an entry or run into the next one, and its photo is looked at again.
 */
internal fun File.appendLines(lines: String) {
    if (length() > 0) {
        RandomAccessFile(this, "rw").use { file ->
            var end = file.length()
            val piece = ByteArray(4096)
            while (end > 0) {
                val from = maxOf(0, end - piece.size)
                file.seek(from)
                file.readFully(piece, 0, (end - from).toInt())
                val last = (end - from).toInt() - 1
                val newline = (last downTo 0).firstOrNull { piece[it] == '\n'.code.toByte() }
                if (newline != null) {
                    end = from + newline + 1
                    break
                }
                end = from
            }
            if (end < file.length()) file.setLength(end)
        }
    }
    appendText(lines)
}
