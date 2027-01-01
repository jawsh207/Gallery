package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Test

class EditBackupsTest {
    @Test
    fun recoveredNames() {
        assertEquals("IMG_1-recovered.jpg", recoveredName("IMG_1.jpg"))
        assertEquals("a.b-recovered.png", recoveredName("a.b.png"))
        assertEquals("plain-recovered", recoveredName("plain"))
    }
}
