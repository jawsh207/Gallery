package app.roll.gallery.recognition

import android.content.Context
import java.io.File

/** What was read in one photo: its id, the change time it was read at, and the text (empty if none). */
data class IndexEntry(val id: Long, val modifiedAt: Long, val text: String)

/** One entry as a line of the index file: id, change time and text, separated by tabs. */
fun formatIndexLine(entry: IndexEntry): String =
    "${entry.id}\t${entry.modifiedAt}\t${entry.text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')}"

/** The entry a line of the index file holds, or null if the line is damaged. */
fun parseIndexLine(line: String): IndexEntry? {
    val parts = line.split('\t', limit = 3)
    if (parts.size < 2) return null
    val id = parts[0].toLongOrNull() ?: return null
    val modified = parts[1].toLongOrNull() ?: return null
    return IndexEntry(id, modified, parts.getOrElse(2) { "" })
}

/**
 * The text read in photos, kept in one file in Gallery's private storage so
 * searching doesn't read photos again. Photos with no text are listed too, with empty text,
 * so they aren't read twice. A photo edited since it was read is read again; entries for
 * deleted photos are dropped when the indexer next tidies up. Only text is kept, never images.
 */
class TextIndex(context: Context) {
    private val file = File(context.filesDir, "text_index.tsv")

    /** Everything read so far, by photo id. Later lines win, so re-reads simply append. */
    fun load(): Map<Long, IndexEntry> {
        if (!file.exists()) return emptyMap()
        val entries = HashMap<Long, IndexEntry>()
        file.forEachLine { line -> parseIndexLine(line)?.let { entries[it.id] = it } }
        return entries
    }

    /** Follows the file as more text is added to it, without reading it all again. */
    fun tail(): IndexTail = IndexTail(file)

    /** Adds [entries] to the end of the file. */
    fun append(entries: List<IndexEntry>) {
        if (entries.isEmpty()) return
        file.appendLines(entries.joinToString("") { formatIndexLine(it) + "\n" })
    }

    /** Replaces the whole file with [entries], dropping old and repeated lines. */
    fun rewrite(entries: Collection<IndexEntry>) {
        val temp = File(file.parentFile, file.name + ".new")
        temp.writeText(entries.joinToString("") { formatIndexLine(it) + "\n" })
        temp.renameTo(file)
    }

    /**
     * [known] (what [load] gave) without the photos [ids], which are then read again. Only the first
     * time it's asked; after that [known] as it is.
     */
    fun dropOnce(known: Map<Long, IndexEntry>, ids: Set<Long>): Map<Long, IndexEntry> {
        val done = File(file.parentFile, "text_index_long_read")
        if (done.exists()) return known
        val left = known.filterKeys { it !in ids }
        if (left.size < known.size) rewrite(left.values)
        done.writeText("")
        return left
    }

    /** Deletes everything read, for when reading text is turned off. */
    fun clear() {
        file.delete()
    }
}
