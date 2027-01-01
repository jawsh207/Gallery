package app.roll.gallery.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Test

class EditBackupsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun recoveredNames() {
        assertEquals("IMG_1-recovered.jpg", recoveredName("IMG_1.jpg"))
        assertEquals("a.b-recovered.png", recoveredName("a.b.png"))
        assertEquals("plain-recovered", recoveredName("plain"))
    }

    @Test
    fun onlyLeftoversFromBeforeAreCleared() {
        val saving = File(folder.root, "saving").apply { mkdirs() }
        val old = File(saving, "old").apply { writeText("x"); setLastModified(1_000_000) }
        val new = File(saving, "new").apply { writeText("x"); setLastModified(3_000_000) }
        val other = File(folder.root, "other").apply { writeText("x"); setLastModified(1_000_000) }
        clearLeftovers(folder.root, startedAt = 2_000_000)
        assertFalse(old.exists())
        assertTrue(new.exists())
        assertTrue(other.exists())
    }
}
