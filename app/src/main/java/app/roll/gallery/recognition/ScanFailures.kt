package app.roll.gallery.recognition

import android.content.Context
import java.io.File

/** What a photo is looked at for, each by a model of its own. */
enum class ScanKind { Text, Faces, Description }

/** How many times looking at a photo may fail before it's put down as having nothing in it. */
const val MAX_TRIES = 3

/**
 * Photos that couldn't be looked at, and how many times that was tried, in a small file in
 * Gallery's private storage. A failure may pass (the phone was short of memory, or the file was
 * still arriving), so the photo is tried again on later runs; but one that's damaged never works,
 * and trying it for ever would wear the battery. Used by several models at once.
 */
class ScanFailures(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "scan_failures.tsv"))

    private data class Key(val kind: ScanKind, val id: Long, val modifiedAt: Long)

    private val tries = HashMap<Key, Int>()

    init {
        runCatching { if (file.exists()) file.readLines() else emptyList() }.getOrDefault(emptyList()).forEach { line ->
            val parts = line.split('\t')
            val kind = ScanKind.entries.firstOrNull { it.name == parts[0] } ?: return@forEach
            val id = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
            val modifiedAt = parts.getOrNull(2)?.toLongOrNull() ?: return@forEach
            val count = parts.getOrNull(3)?.toIntOrNull() ?: return@forEach
            tries[Key(kind, id, modifiedAt)] = count
        }
    }

    /**
     * Notes that looking at photo [id], as it was at [modifiedAt], for [kind] failed. Returns
     * whether to give up on it: that was the last of its [MAX_TRIES].
     */
    @Synchronized
    fun failed(kind: ScanKind, id: Long, modifiedAt: Long): Boolean {
        val key = Key(kind, id, modifiedAt)
        val count = (tries[key] ?: 0) + 1
        if (count >= MAX_TRIES) tries.remove(key) else tries[key] = count
        return count >= MAX_TRIES
    }

    /** Keeps only what [still] says can matter: photos that are still there. */
    @Synchronized
    fun keepOnly(still: (Long) -> Boolean) {
        tries.keys.removeAll { !still(it.id) }
    }

    /** Forgets every failure of [kind], for when that's turned off. */
    @Synchronized
    fun forget(kind: ScanKind) {
        tries.keys.removeAll { it.kind == kind }
    }

    /** Writes them to the file; beside it first, so a crash can't leave half of one. */
    @Synchronized
    fun save() {
        if (tries.isEmpty()) {
            file.delete()
            return
        }
        val temp = File(file.parentFile, file.name + ".new")
        temp.writeText(tries.entries.joinToString("") { (key, count) -> "${key.kind.name}\t${key.id}\t${key.modifiedAt}\t$count\n" })
        temp.renameTo(file)
    }
}
