package app.roll.gallery.data

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDatesTest {
    private val now = LocalDateTime.of(2026, 11, 17, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun at(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi, s).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun date(name: String) = dateFromName(name, ZoneOffset.UTC, now)

    @Test
    fun readsCameraAndAppNames() {
        assertEquals(at(2024, 5, 12, 14, 30), date("IMG_20240512_143000.jpg"))
        assertEquals(at(2024, 5, 12, 14, 30), date("PXL_20240512_143000123.jpg"))
        assertEquals(at(2024, 5, 12, 14, 30), date("Screenshot_2024-05-12-14-30-00.png"))
        assertEquals(at(2024, 5, 12, 14, 30, 5), date("signal-2024-05-12-143005.jpg"))
        assertEquals(at(2024, 5, 12), date("IMG-20240512-WA0001.jpg"))
        assertEquals(at(2019, 3, 1, 8, 15, 22), date("20190301_081522.jpg"))
    }

    @Test
    fun readsMillisecondNames() {
        assertEquals(1715524200000L, date("1715524200000.jpg"))
    }

    @Test
    fun ignoresNamesWithoutBelievableDates() {
        assertNull(date("holiday.jpg"))
        assertNull(date("IMG_1234.jpg"))
        assertNull(date("IMG_20991231_000000.jpg"))
        assertNull(date("IMG_20241332_000000.jpg"))
        assertNull(date("photo_12345678901234567.jpg"))
    }

    @Test
    fun writesExifDates() {
        val (date, offset) = exifDateTime(at(2024, 5, 12, 14, 30), java.time.ZoneOffset.ofHours(-4))
        assertEquals("2024:05:12 10:30:00", date)
        assertEquals("-04:00", offset)
    }

    @Test
    fun datesAreOnlyOfferedWhereTheyCanBeWritten() {
        assertTrue(canSetDate("image/jpeg"))
        assertTrue(canSetDate("video/mp4"))
        assertFalse(canSetDate("image/gif"))
        assertFalse(canSetDate("image/heic"))
        assertFalse(canSetDate("video/x-matroska"))
    }

    @Test
    fun aMissingTimeZoneIsWorkedOut() {
        val zone = java.time.ZoneId.of("America/New_York")
        // Shown at noon in Berlin's winter, so that's where the camera's clock was.
        assertEquals("+01:00", missingOffset("2024:03:04 12:00:00", at(2024, 3, 4, 11) + 250, zone))
        assertEquals("-05:00", missingOffset("2024:03:04 12:00:00", at(2026, 1, 1, 9, 7), zone))
        assertEquals("-04:00", missingOffset("2024:07:04 12:00:00", at(2026, 1, 1, 9, 7), zone))
        assertNull(missingOffset("    :  :     :  :  ", 0, zone))
    }

    @Test
    fun datesAreWrittenInPlainDigitsInEveryLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("fa-IR-u-nu-arabext"))
            assertEquals("2024:05:12 14:30:00" to "+00:00", exifDateTime(at(2024, 5, 12, 14, 30), ZoneOffset.UTC))
            assertEquals("Collage_20240512_143000.jpg", creationName("Collage", "jpg", at(2024, 5, 12, 14, 30), ZoneOffset.UTC))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun someNamesHoldOnlyADay() {
        fun onlyDay(name: String) = isOnlyADay(name, date(name)!!, ZoneOffset.UTC)
        assertTrue(onlyDay("IMG-20240512-WA0001.jpg"))
        assertFalse(onlyDay("IMG_20240512_143000.jpg"))
    }

    @Test
    fun aPhotosOwnDateIsRead() {
        val zone = java.time.ZoneId.of("America/New_York")
        assertEquals(at(2024, 3, 4, 17), exifMillis("2024:03:04 12:00:00", null, zone))
        assertEquals(at(2024, 3, 4, 11), exifMillis("2024:03:04 12:00:00", "+01:00", zone))
        // An offset that can't be read is as good as none.
        assertEquals(at(2024, 3, 4, 17), exifMillis("2024:03:04 12:00:00", "  :  ", zone))
        assertNull(exifMillis("0000:00:00 00:00:00", null, zone))
    }

    @Test
    fun onlyPhotosWithNoKnownTimeAreLookedInto() {
        val undated = testMedia(1, at(2024, 3, 4)).copy(timeKnown = false, mimeType = "image/jpeg")
        assertTrue(mayHoldDate(undated))
        assertFalse(mayHoldDate(undated.copy(timeKnown = true)))
        assertFalse(mayHoldDate(undated.copy(mimeType = "image/png")))
        assertFalse(mayHoldDate(undated.copy(isVideo = true, mimeType = "video/mp4")))
    }

    @Test
    fun aFileWithNothingInsideIsDatedByItsNameThenItsChange() {
        fun dated(name: String, changed: Long) = dateOfFile(name, changed, ZoneOffset.UTC)
        val sent = at(2024, 5, 12, 15, 42)
        assertEquals(at(2024, 5, 12, 14, 30) to true, dated("IMG_20240512_143000.jpg", sent))
        // Changed on the day in its name, so that's the time too; otherwise only the day is known.
        assertEquals(sent to false, dated("IMG-20240512-WA0001.jpg", sent))
        assertEquals(at(2024, 5, 12, 0) to false, dated("IMG-20240512-WA0001.jpg", at(2026, 1, 1, 9)))
        assertEquals(sent to false, dated("holiday.jpg", sent))
    }

    @Test
    fun aVideosOwnDateIsRead() {
        assertEquals(at(2024, 5, 12, 14, 30), videoDateMillis("20240512T143000.000Z"))
        assertNull(videoDateMillis("19040101T000000.000Z"))
        assertNull(videoDateMillis("yesterday"))
    }
}
