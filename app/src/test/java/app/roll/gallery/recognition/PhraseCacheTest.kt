package app.roll.gallery.recognition

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhraseCacheTest {
    private val made = mapOf("a photo of a dog" to floatArrayOf(0.5f, -1f), "a photo" to floatArrayOf(0.25f, 3f))

    @Test
    fun comesBackTheSame() {
        val read = parsePhrases(formatPhrases(made, 42), 42)!!
        assertEquals(made.keys, read.keys)
        for ((phrase, v) in made) assertArrayEquals(v, read.getValue(phrase), 0f)
    }

    @Test
    fun anotherInstallOrDamageIsRefused() {
        val text = formatPhrases(made, 42)
        assertNull(parsePhrases(text, 43))
        assertNull(parsePhrases(text + "half a li", 42))
        assertNull(parsePhrases("", 42))
    }
}
