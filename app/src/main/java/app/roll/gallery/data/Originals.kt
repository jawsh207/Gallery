package app.roll.gallery.data

import android.graphics.BitmapFactory
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import java.io.InputStream

/**
 * Reading photos and videos with everything in them. Android blanks out where a photo was taken
 * when an app without the media location permission opens it, without saying so, so a copy made
 * that way has lost its location for good. Anything that copies a file, or writes one back, reads
 * it through here. Gallery itself never shows or uses the location.
 */

/** Whether Gallery may read where photos were taken, and so can copy files whole. */
fun Context.canReadLocation(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * The address that opens [media] whole, or null if Android would only give a copy with the
 * location blanked out. Files outside the media store are never blanked, so theirs is unchanged.
 */
fun Context.wholeUri(media: Media): Uri? {
    val uri = media.uri
    if (uri.authority != MediaStore.AUTHORITY) return uri
    // Asking for the original makes Android refuse outright rather than blank things quietly.
    return runCatching {
        MediaStore.setRequireOriginal(uri).also { original -> requireNotNull(contentResolver.openInputStream(original)).close() }
    }.getOrNull()
}

/** Opens [media] to read, whole if Android allows it, otherwise with its location blanked out. */
fun Context.openOriginal(media: Media): InputStream =
    requireNotNull(contentResolver.openInputStream(wholeUri(media) ?: media.uri)) { "can't open the file" }

/** The width and height of the picture in [input], read without decoding it. */
internal fun pictureSize(input: InputStream): Pair<Int, Int> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(input, null, options)
    return options.outWidth to options.outHeight
}
