package app.roll.gallery.intents

import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import app.roll.gallery.data.exifMillis
import app.roll.gallery.data.videoDateMillis
import app.roll.gallery.data.dateOfFile
import app.roll.gallery.data.MediaStoreSource
import java.time.ZoneId
import android.content.ContentResolver
import java.io.File
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import app.roll.gallery.data.Media
import app.roll.gallery.data.PickKinds
import app.roll.gallery.data.pickKinds

/** Something another app asked Gallery to do when it opened it. */
sealed interface ExternalRequest {
    /**
     * Show one photo or video: "Open with Gallery" from a file manager, or the camera's
     * thumbnail (Android's "review" action).
     */
    data class View(val uri: Uri, val mimeType: String?) : ExternalRequest

    /**
     * Edit a photo another app handed over: "Edit" on a new screenshot, or Gallery chosen from
     * a share sheet. [canWrite] when that app allowed changing the original (Edit usually
     * does); otherwise the edit can only be saved as a copy.
     */
    data class Edit(val uri: Uri, val mimeType: String?, val canWrite: Boolean) : ExternalRequest

    /** Choose photos or videos and hand them back; [multiple] when the app accepts several. */
    data class Pick(val kinds: PickKinds, val multiple: Boolean) : ExternalRequest
}

/**
 * What [intent] asks for, or null when Gallery was simply opened. A file's type is null when the
 * intent doesn't say it; the app it came from is asked later (see [externalMedia]).
 */
fun parseRequest(context: Context, intent: Intent?): ExternalRequest? {
    intent ?: return null
    return when (intent.action) {
        Intent.ACTION_VIEW, MediaStore.ACTION_REVIEW, MediaStore.ACTION_REVIEW_SECURE ->
            intent.data?.takeIf { isTheirs(context, it) }?.let { ExternalRequest.View(it, intent.type) }
        Intent.ACTION_EDIT -> intent.data?.takeIf { isTheirs(context, it) }?.let { ExternalRequest.Edit(it, intent.type, canWrite(context, it)) }
        Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.takeIf { isTheirs(context, it) }?.let {
            ExternalRequest.Edit(it, intent.type, canWrite(context, it))
        }
        Intent.ACTION_GET_CONTENT, Intent.ACTION_PICK -> {
            val types = listOfNotNull(intent.resolveType(context)) +
                intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty()
            ExternalRequest.Pick(pickKinds(types), intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        }
        else -> null
    }
}

/**
 * Whether [uri] is something another app may ask Gallery to open: anything but a file of Gallery's
 * own. An app could otherwise name one in the Locked folder and have it shown without the screen
 * lock.
 */
private fun isTheirs(context: Context, uri: Uri): Boolean {
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) return true
    val file = uri.path?.let { runCatching { File(it).canonicalFile }.getOrNull() } ?: return false
    return uri.scheme == ContentResolver.SCHEME_FILE && listOf(context.dataDir, context.createDeviceProtectedStorageContext().dataDir).none {
        file.startsWith(it.canonicalFile)
    }
}

/** Whether Gallery was allowed to change the file at [uri] (the app that handed it over said so). */
private fun canWrite(context: Context, uri: Uri): Boolean =
    context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

/**
 * Describes a file another app handed over, from what its provider will say: the name and size
 * every provider gives, and when it was taken if it's in the media store. Anything unknown is
 * left empty; the viewer only needs the address and whether it's a video. The other app may take
 * a while to answer, so this isn't for the main thread.
 */
fun externalMedia(context: Context, uri: Uri, mimeType: String?): Media {
    // Many apps only say "image/*". The exact kind decides how an edit is saved, so it's asked for.
    val type = mimeType?.takeUnless { it.endsWith("/*") }
        ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?: mimeType ?: "image/*"
    var name = uri.lastPathSegment.orEmpty()
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
    }
    val zone = ZoneId.systemDefault()
    val isVideo = type.startsWith("video/")
    var takenAt = 0L
    var changed = 0L
    if (uri.authority == MediaStore.AUTHORITY) {
        runCatching {
            val columns = arrayOf(MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED)
            context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    takenAt = c.getLong(0)
                    changed = c.getLong(1) * 1000
                }
            }
        }
    }
    val (filmedAt, duration) = if (isVideo) videoTimes(context, uri) else 0L to 0L
    if (takenAt <= 0) {
        // As in Gallery itself (see [MediaStoreSource.load]), so an edit stays in its place, except
        // that the date inside is looked for here, as only the media store would have read it.
        val (fromFile, exact) = dateOfFile(name, changed, zone)
        val inside = if (isVideo) filmedAt else if (exact) 0 else photoTime(context, uri, zone)
        takenAt = inside.takeIf { it > 0 } ?: fromFile
    }
    return Media(
        id = uri.hashCode().toLong(), isVideo = isVideo, mimeType = type,
        takenAt = takenAt.takeIf { it > 0 } ?: System.currentTimeMillis(), modifiedAt = 0,
        width = 0, height = 0, durationMs = duration, albumId = 0, albumName = "", path = "", fileName = name,
        sizeBytes = size, isFavorite = false, isTrashed = false, expiresAt = 0, externalUri = uri, timeKnown = takenAt > 0,
    )
}

/** The date inside the photo at [uri], taken to be in [zone] if it doesn't say, in milliseconds since 1970; 0 if there's none. */
private fun photoTime(context: Context, uri: Uri, zone: ZoneId): Long = runCatching {
    val exif = requireNotNull(context.contentResolver.openInputStream(uri)).use { ExifInterface(it) }
    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { exifMillis(it, exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL), zone) }
}.getOrNull() ?: 0

/** When the video at [uri] was filmed (milliseconds since 1970) and how long it is (milliseconds); 0 for what it doesn't say. */
private fun videoTimes(context: Context, uri: Uri): Pair<Long, Long> {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val filmed = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::videoDateMillis)
        (filmed ?: 0L) to (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
    } catch (_: Exception) {
        0L to 0L
    } finally {
        runCatching { retriever.release() }
    }
}
