package app.roll.gallery.data

import android.content.ContentResolver
import java.io.SyncFailedException
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File
import java.util.Collections
import org.json.JSONObject

/**
 * Writes a changed photo (an edit, or a new date) over the original without risking it. Writing
 * over a file empties it first, so a full disk or the app being stopped half way would leave
 * neither version. A copy of the original is kept in Gallery's private storage until the new one
 * is completely written; if that fails the original is put back, and if the app was stopped,
 * [recover] does it the next time Gallery opens.
 */
class EditBackups(private val context: Context) {
    private val resolver = context.contentResolver
    private val dir = File(context.filesDir, "edit_backup")

    /** Replaces [media]'s file with [edited]. Throws if it couldn't, with the original put back. */
    fun replace(media: Media, edited: File) {
        dir.mkdirs()
        val name = System.nanoTime().toString()
        val backup = File(dir, "$name.original")
        val note = File(dir, "$name.json")
        busy += name
        try {
            context.openOriginal(media).use { input -> backup.writeSynced { input.copyTo(it) } }
            val json = JSONObject().apply {
                put("uri", media.uri.toString())
                put("name", media.fileName)
                put("mime", media.mimeType)
                put("path", media.path)
                put("taken", media.takenAt)
                put("size", edited.length())
            }
            note.writeSynced { it.write(json.toString().toByteArray()) }
            try {
                resolver.writeFile(media.uri, edited)
            } catch (e: Exception) {
                // If putting it back fails too, the backup stays for recover() to try again.
                if (runCatching { resolver.writeFile(media.uri, backup) }.isSuccess) forget(backup, note)
                throw e
            }
            forget(backup, note)
        } catch (e: Exception) {
            // Without a note the original was never touched, so its copy isn't needed.
            if (!note.exists()) backup.delete()
            throw e
        } finally {
            busy -= name
        }
    }

    /**
     * Finishes what a save that was cut short left behind: puts the original back, or, if Android
     * no longer allows writing to it, saves it as a new "-recovered" file in the same album. Needs
     * photo access: without it every original looks gone, and would be saved a second time.
     */
    fun recover() {
        // Notes are removed last, so one on its own is from a save that was finished with.
        for (note in dir.listFiles { file -> file.extension == "json" }.orEmpty()) {
            val name = note.nameWithoutExtension
            if (name !in busy && !File(dir, "$name.original").exists()) note.delete()
        }
        for (backup in dir.listFiles { file -> file.extension == "original" }.orEmpty()) {
            val name = backup.nameWithoutExtension
            if (name in busy) continue
            val note = File(dir, "$name.json")
            // Stopped before the original was touched.
            if (!note.exists()) {
                backup.delete()
                continue
            }
            val json = runCatching { JSONObject(note.readText()) }.getOrNull()
            // The note is finished before the original is touched, so half a note means it's whole.
            if (json == null) {
                forget(backup, note)
                continue
            }
            runCatching {
                val uri = Uri.parse(json.getString("uri"))
                val now = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()
                val settled = now == json.getLong("size") || now == backup.length()
                if (settled || runCatching { resolver.writeFile(uri, backup) }.isSuccess || saveRecovered(backup, json)) forget(backup, note)
            }
        }
    }

    private fun saveRecovered(backup: File, json: JSONObject): Boolean {
        val fileName = json.getString("name")
        val path = json.optString("path")
        val taken = json.optLong("taken")
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, recoveredName(fileName))
            put(MediaColumns.MIME_TYPE, json.getString("mime"))
            put(MediaColumns.RELATIVE_PATH, restorePath(path, isVideo = false))
            put(MediaColumns.DATE_TAKEN, taken)
            put(MediaColumns.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return false
        return runCatching {
            resolver.writeFile(target, backup)
            resolver.publish(target, taken)
        }.onFailure { resolver.delete(target, null, null) }.isSuccess
    }

    private fun forget(backup: File, note: File) {
        backup.delete()
        note.delete()
    }

    private companion object {
        /** Saves under way in this process, which [recover] must leave alone. */
        val busy: MutableSet<String> = Collections.synchronizedSet(HashSet())
    }
}

/**
 * Fills the file at [target] with [from], in place of anything in it, and waits until it's really
 * on the storage. Throws if it couldn't all be written.
 */
internal fun ContentResolver.writeFile(target: Uri, from: File) {
    // "wt" truncates, so a smaller result doesn't leave the old file's tail behind.
    val descriptor = requireNotNull(openFileDescriptor(target, "wt")) { "can't write the file" }
    ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { out ->
        from.inputStream().use { it.copyTo(out) }
        out.flush()
        try {
            out.fd.sync()
        } catch (e: SyncFailedException) {
            // Another app's file may be a pipe, which can't be synced. Anything else is a failure.
            if (descriptor.statSize >= 0) throw e
        }
    }
}

/**
 * Deletes working files in Gallery's cache left by a save or a video that was stopped part way
 * (photos being saved, videos being made). Only ones from before this process began ([startedAt],
 * in milliseconds since 1970), so nothing under way is touched.
 */
fun clearLeftovers(cacheDir: File, startedAt: Long) {
    for (folder in listOf("saving", "making")) {
        File(cacheDir, folder).listFiles { file -> file.lastModified() < startedAt }.orEmpty().forEach { it.delete() }
    }
}

/** Writes this file with [write] and waits until it's really on the storage, not just on its way there. */
fun File.writeSynced(write: (java.io.OutputStream) -> Unit) {
    outputStream().use { out ->
        write(out)
        out.flush()
        out.fd.sync()
    }
}

/** The name for a photo put back beside a save that was cut short: "IMG_1.jpg" becomes "IMG_1-recovered.jpg". */
fun recoveredName(fileName: String): String {
    val extension = fileName.substringAfterLast('.', "")
    val base = fileName.substringBeforeLast('.', fileName).ifBlank { "photo" }
    return if (extension.isEmpty()) "$base-recovered" else "$base-recovered.$extension"
}
