package app.roll.gallery.data

import java.security.MessageDigest
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size

/**
 * Works out [media]'s [differenceHash] from Android's small cached thumbnail, so even a large
 * library is quick to go through: no full-size photo is decoded. Null if there's no thumbnail.
 */
fun hashPhoto(resolver: ContentResolver, media: Media): Long? = runCatching {
    val thumbnail = resolver.loadThumbnail(media.uri, Size(64, 64), null)
    val small = Bitmap.createScaledBitmap(thumbnail, 9, 8, true)
    val pixels = IntArray(72)
    small.getPixels(pixels, 0, 9, 0, 0, 9, 8)
    if (small !== thumbnail) small.recycle()
    thumbnail.recycle()
    differenceHash(
        IntArray(72) { i ->
            val c = pixels[i]
            (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        },
    )
}.getOrNull()

/**
 * A checksum (SHA-256) of [media]'s whole file, which only exact copies share; null if it can't be
 * read. [onBlock] runs between pieces, so reading a big file can be stopped by throwing from it.
 */
fun fileChecksum(resolver: ContentResolver, media: Media, onBlock: () -> Unit = {}): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    val input = runCatching { resolver.openInputStream(media.uri) }.getOrNull() ?: return null
    return input.use {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            onBlock()
            val n = runCatching { it.read(buffer) }.getOrNull() ?: return null
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}
