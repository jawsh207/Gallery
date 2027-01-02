package app.roll.gallery.data

import android.os.Bundle
import java.util.Collections
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File
import kotlin.random.Random
import org.json.JSONObject

/**
 * The Locked folder: photos and videos kept in Gallery's own private storage instead of the
 * shared media store, so other apps (and Gallery's other screens) can't see them. The one place
 * Gallery keeps files of its own. Each item is its file plus a small ".json" note of what the
 * media store knew about it (name, type, dates, size, folder, favorite), so it can be put back as it was.
 *
 * The folder is left out of Android's backups and moves to a new phone with nothing: removing
 * Gallery deletes it. Screens check the screen lock before showing it.
 */
class LockedFolder(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    private val dir = File(context.filesDir, LOCKED_DIR)

    /** Everything in the folder, newest first. */
    fun list(): List<Media> {
        val notes = dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty()
        return notes.mapNotNull { note -> runCatching { read(note) }.getOrNull() }
            .sortedWith(compareByDescending<Media> { it.takenAt }.thenByDescending { it.id })
    }

    /**
     * Copies [media] into the folder and returns it as it now is there, or null if the copy
     * failed. It counts as half moved, with the original's address in its note, until [settle]
     * hears whether the original was deleted. The copy is whole, location included, if Android
     * allows it (see [openOriginal]), and safely on the storage before this returns, since the
     * original is deleted next. The original isn't touched; the caller deletes it once the copy
     * is safe.
     */
    fun add(media: Media): Media? {
        dir.mkdirs()
        val id = Random.nextLong() and Long.MAX_VALUE
        val extension = media.fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() && it.length <= 5 } ?: "bin"
        val file = File(dir, "$id.$extension")
        val note = File(dir, "$id.json")
        moving += id
        return runCatching {
            context.openOriginal(media).use { input -> file.writeSynced { input.copyTo(it) } }
            check(file.length() > 0) { "nothing was copied" }
            val json = JSONObject().apply {
                put("file", file.name)
                put("name", media.fileName)
                put("mime", media.mimeType)
                put("video", media.isVideo)
                put("taken", media.takenAt)
                put("width", media.width)
                put("height", media.height)
                put("duration", media.durationMs)
                put("path", media.path)
                put("album", media.albumName)
                put("favorite", media.isFavorite)
                put(ORIGINAL, media.uri.toString())
            }
            note.writeSynced { it.write(json.toString().toByteArray()) }
            read(note)
        }.onFailure {
            // Leave nothing half-copied behind.
            file.delete()
            note.delete()
            moving -= id
        }.getOrNull()
    }

    /**
     * Ends the move of [copies] into the folder: [deleted] when Android deleted every original. If
     * it didn't, each original is looked for, and a copy is removed only if its original is
     * certainly still there; otherwise the copy may be the last one. Returns the copies kept.
     */
    fun settle(copies: List<Media>, deleted: Boolean): List<Media> = copies.filter { copy ->
        val note = File(dir, "${copy.id}.json")
        val kept = runCatching { settle(note, deleted) }.getOrDefault(true)
        moving -= copy.id
        // Never said to be locked without looking: this is the only copy by now.
        kept && has(copy)
    }

    /**
     * Ends moves that were cut short, when the app was stopped while Android was asking, and
     * clears away files left by ones stopped while still copying. Moves still going on in this
     * process are left alone. Not to be called while Android may still be asking about one.
     */
    fun settleInterrupted() {
        unfinishedCopies(dir.list().orEmpty().toList(), synchronized(moving) { moving.toSet() }).forEach { File(dir, it).delete() }
        for (note in dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty()) {
            if (note.nameWithoutExtension.toLongOrNull() in moving) continue
            runCatching { settle(note, deleted = false) }
        }
    }

    /** Ends the move [note] tells of, if it's half done; false if that removed the copy. */
    private fun settle(note: File, deleted: Boolean): Boolean {
        val json = JSONObject(note.readText())
        val original = json.optString(ORIGINAL).ifEmpty { return true }
        val file = File(dir, json.getString("file"))
        when (if (deleted) false else isThere(Uri.parse(original), json.optString("name"), file.length())) {
            true -> {
                file.delete()
                note.delete()
                return false
            }
            false -> {
                json.remove(ORIGINAL)
                val finished = File(dir, "${note.name}.new")
                finished.writeSynced { it.write(json.toString().toByteArray()) }
                finished.renameTo(note)
            }
            // Can't tell now; looked for again the next time Gallery opens.
            null -> Unit
        }
        return true
    }

    /**
     * Whether the media store still has the file it had at [uri], going by its [name] and [size]
     * too, since an address could come to mean another file. Null if it doesn't answer.
     */
    private fun isThere(uri: Uri, name: String, size: Long): Boolean? = runCatching {
        val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        resolver.query(uri, arrayOf(MediaColumns.DISPLAY_NAME, MediaColumns.SIZE), args, null)?.use { c ->
            c.moveToFirst() && c.getString(0) == name && c.getLong(1) == size
        }
    }.getOrNull()

    /** Whether [copy]'s file really is in the folder. */
    fun has(copy: Media): Boolean = (copy.externalUri?.path?.let(::File)?.length() ?: 0) > 0

    /** Deletes [media] from the folder for good. */
    fun delete(media: Media) {
        val file = media.externalUri?.path?.let(::File) ?: return
        file.delete()
        File(dir, "${media.id}.json").delete()
    }

    /**
     * Puts [media] back among the phone's photos, in the folder it came from when Android
     * allows (otherwise in Pictures), then removes it from the Locked folder. The locked file is
     * the only one there is, so it's only removed once the new one is all there and really on the
     * storage. Returns whether it worked; on failure it stays locked.
     */
    fun restore(media: Media): Boolean = runCatching {
        val file = requireNotNull(media.externalUri?.path?.let(::File))
        val collection = if (media.isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, media.fileName)
            put(MediaColumns.MIME_TYPE, media.mimeType)
            put(MediaColumns.RELATIVE_PATH, restorePath(media.path, media.isVideo))
            put(MediaColumns.DATE_TAKEN, media.takenAt)
            put(MediaColumns.IS_PENDING, 1)
        }
        val target: Uri = requireNotNull(resolver.insert(collection, values))
        try {
            resolver.writeFile(target, file)
            check(resolver.openFileDescriptor(target, "r")?.use { it.statSize } == file.length()) { "the new file isn't whole" }
            resolver.publish(target, media.takenAt)
            // Gallery's own file now, so this needs no asking. Not worth failing for.
            if (media.isFavorite) {
                runCatching { resolver.update(target, ContentValues().apply { put(MediaColumns.IS_FAVORITE, 1) }, null, null) }
            }
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw e
        }
        delete(media)
    }.isSuccess

    /** One item from its note; its id is the note's name, so it stays the same between visits. */
    private fun read(note: File): Media {
        val json = JSONObject(note.readText())
        val file = File(dir, json.getString("file"))
        require(file.exists())
        return Media(
            id = note.nameWithoutExtension.toLong(),
            isVideo = json.optBoolean("video"),
            mimeType = json.optString("mime", "image/jpeg"),
            takenAt = json.optLong("taken", file.lastModified()),
            modifiedAt = file.lastModified() / 1000,
            width = json.optInt("width"),
            height = json.optInt("height"),
            durationMs = json.optLong("duration"),
            albumId = 0,
            albumName = json.optString("album"),
            path = json.optString("path"),
            fileName = json.optString("name", file.name),
            sizeBytes = file.length(),
            isFavorite = json.optBoolean("favorite"),
            isTrashed = false,
            expiresAt = 0,
            externalUri = Uri.fromFile(file),
        )
    }

    private companion object {
        /** The folder inside Gallery's private files; also named in the backup rules. */
        const val LOCKED_DIR = "locked"

        /** In a note, the original's address while it's half moved. */
        const val ORIGINAL = "original"

        /** Items being moved in by this process, by id. */
        val moving: MutableSet<Long> = Collections.synchronizedSet(HashSet())
    }
}

/**
 * Which of the file [names] in the Locked folder were left by a copy that was stopped part way:
 * the note is written last, so they have none. Their originals were never touched. Items still
 * being copied in ([moving], by id) are left out, as is anything that isn't named like an item.
 */
fun unfinishedCopies(names: List<String>, moving: Set<Long>): List<String> {
    val noted = names.filter { it.endsWith(".json") }.mapTo(HashSet()) { it.removeSuffix(".json") }
    return names.filter { name ->
        val id = name.substringBefore('.')
        !name.endsWith(".json") && !name.endsWith(".json.new") && id.toLongOrNull().let { it != null && it !in moving } && id !in noted
    }
}

/**
 * Where a locked item goes back to: the folder it came from if Android lets that kind of file
 * live there, otherwise Pictures.
 */
fun restorePath(originalPath: String, isVideo: Boolean): String =
    if (originalPath.isNotBlank() && canHold(originalPath, isVideo)) originalPath else "Pictures/"
