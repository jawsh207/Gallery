package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavingTest {
    @Test
    fun editedNames() {
        assertEquals("IMG_1234-edited.jpg", editedName("IMG_1234.jpg", "jpg"))
        assertEquals("PXL_1-edited.jpg", editedName("PXL_1.heic", "jpg"))
        assertEquals("scan-edited.png", editedName("scan", "png"))
        assertEquals("photo-edited.jpg", editedName(".jpg", "jpg"))
    }

    @Test
    fun overwritableTypes() {
        assertTrue(canOverwrite("image/jpeg"))
        assertTrue(canOverwrite("IMAGE/PNG"))
        assertFalse(canOverwrite("image/heic"))
        assertFalse(canOverwrite("image/gif"))
    }

    private fun bytes(vararg parts: Any): ByteArray = parts.fold(ByteArray(0)) { all, part ->
        all + when (part) {
            is String -> part.toByteArray(Charsets.ISO_8859_1)
            is Int -> byteArrayOf((part shr 24).toByte(), (part shr 16).toByte(), (part shr 8).toByte(), part.toByte())
            else -> part as ByteArray
        }
    }

    @Test
    fun movingPictures() {
        fun webp(kind: String, flags: Int) = bytes("RIFF", 0, "WEBP", kind, 10, byteArrayOf(flags.toByte(), 0, 0, 0))
        assertTrue(isAnimated(webp("VP8X", 0x12)))
        assertFalse(isAnimated(webp("VP8X", 0x10)))
        assertFalse(isAnimated(webp("VP8 ", 0x02)))
        fun png(vararg parts: Any) = bytes("\u0089PNG\r\n\u001a\n", 13, "IHDR", ByteArray(13), 0, *parts)
        assertTrue(isAnimated(png(8, "acTL", ByteArray(8), 0, 5, "IDAT")))
        assertFalse(isAnimated(png(5, "IDAT", ByteArray(5), 0, 8, "acTL")))
        assertFalse(isAnimated(png(-1, "tEXt")))
        assertFalse(isAnimated(ByteArray(0)))
        assertFalse(isAnimated(bytes("JFIF and more than enough after it")))
    }

    @Test
    fun hdrPhotos() {
        assertTrue(hasHdr(bytes("...xmlns:hdrgm=\"x\" hdrgm:Version=\"1.0\"...")))
        assertTrue(hasHdr(bytes("urn:iso:std:iso:ts:21496:-1")))
        assertFalse(hasHdr(bytes("an ordinary photo")))
    }

    @Test
    fun longScreenshotsAreSavedWhole() {
        assertEquals(1f, saveScale(1080, 15_000, "image/png"), 0f)
        assertEquals(1f, saveScale(4000, 3000, "image/jpeg"), 0f)
        // A 108-megapixel photo still ends up 8192 pixels long.
        assertEquals(8192f, saveScale(12_000, 9000, "image/jpeg") * 12_000, 2f)
        // No longer than a WebP can be.
        assertEquals(16_000f, saveScale(1080, 20_000, "image/webp") * 20_000, 2f)
        // Shrunk to a set longer side when that's what's asked for.
        assertEquals(1280f, fitScale(1080, 15_000, 1280, longest = 1280) * 15_000, 2f)
    }

    @Test
    fun longScreenshotsAreBigEnoughToRead() {
        assertEquals(720f, readScale(1080, 15_000, 1280) * 1080, 1f)
        assertEquals(1280f, readScale(4000, 3000, 1280) * 4000, 1f)
        // A panorama's writing, if any, runs along it, so it isn't read in pieces.
        assertEquals(1280f, readScale(15_000, 1080, 1280) * 15_000, 1f)
        assertTrue(isLong(1080, 3300))
        assertFalse(isLong(1080, 2400))
        assertFalse(isLong(0, 0))
    }
}
