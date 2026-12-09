package app.roll.gallery.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FaceIndexTest {
    @Test
    fun linesRoundTrip() {
        val face = StoredFace(0.1f, 0.25f, 0.2f, 0.3f, floatArrayOf(0.5f, -0.5f))
        val entry = FaceEntry(7, 1700000000, listOf(face, face.copy(left = 0.6f)))
        assertEquals(entry, parseFaceLine(formatFaceLine(entry)))
    }

    @Test
    fun photosWithoutFaces() {
        val entry = FaceEntry(7, 1, emptyList())
        assertEquals("7\t1\t", formatFaceLine(entry))
        assertEquals(entry, parseFaceLine("7\t1\t"))
        assertEquals(entry, parseFaceLine("7\t1"))
    }

    @Test
    fun animalsAndTheCheckRoundTrip() {
        val face = StoredFace(0.1f, 0.25f, 0.2f, 0.3f, floatArrayOf(0.5f, -0.5f))
        val entry = FaceEntry(7, 1, listOf(face, face.copy(animal = true)))
        assertEquals(entry, parseFaceLine(formatFaceLine(entry)))
        val unchecked = entry.copy(checked = false)
        assertEquals(unchecked, parseFaceLine(formatFaceLine(unchecked)))
    }

    @Test
    fun linesFromBeforeTheCheckAreLookedAtAgain() {
        val old = formatFaceLine(FaceEntry(7, 1, listOf(StoredFace(0.1f, 0.2f, 0.3f, 0.4f, floatArrayOf(1f))))).removeSuffix("\tc")
        assertEquals(false, parseFaceLine(old)!!.checked)
        assertEquals(true, parseFaceLine("7\t1\t")!!.checked)
    }

    @Test
    fun damagedFacesAreSkipped() {
        assertEquals(emptyList<StoredFace>(), parseFaceLine("7\t1\t0.1,0.2:AAAA nonsense")!!.faces)
        assertNull(parseFaceLine("x\t1\t"))
    }
}
