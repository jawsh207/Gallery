package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LockedFolderTest {
    @Test
    fun restoresToTheOriginalFolderWhenAllowed() {
        assertEquals("DCIM/Camera/", restorePath("DCIM/Camera/", isVideo = false))
        assertEquals("Movies/", restorePath("Movies/", isVideo = true))
    }

    @Test
    fun otherwiseToPictures() {
        assertEquals("Pictures/", restorePath("Download/", isVideo = false))
        assertEquals("Pictures/", restorePath("Movies/", isVideo = false))
        assertEquals("Pictures/", restorePath("", isVideo = false))
    }

    @Test
    fun onlyCopiesWithoutANoteAreUnfinished() {
        val names = listOf("1.jpg", "1.json", "2.mp4", "3.jpg", "4.jpg", "4.json", "4.json.new", "5.json", "other.txt")
        assertEquals(listOf("2.mp4"), unfinishedCopies(names, moving = setOf(3L)))
    }
}
