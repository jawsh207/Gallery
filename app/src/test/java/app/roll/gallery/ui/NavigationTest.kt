package app.roll.gallery.ui

import app.roll.gallery.data.MediaSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationTest {
    @Test
    fun screensComeBackAsTheyWere() {
        val screens = listOf(
            Screen.Home, Screen.Search, Screen.Person("p1|2%"), Screen.NewAlbum("100% | fun"),
            Screen.Viewer(MediaSet.Search("50% off | sale"), 7), Screen.Grid(MediaSet.Person("a b")), Screen.Editor(3, moods = true),
        )
        assertEquals(screens, screens.map { decodeScreen(it.encode()) })
    }

    @Test
    fun garbledScreensAreIgnored() {
        for (text in listOf("", "person|%", "person|%zz", "newalbum|%4", "grid|search:%", "viewer|1|person:%g1|false", "viewer|x|all")) {
            assertNull(text, decodeScreen(text))
        }
    }
}
