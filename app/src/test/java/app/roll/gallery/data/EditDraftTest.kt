package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditDraftTest {
    @Test
    fun editsComeBackAsTheyWere() {
        val edits = Edits(
            quarterTurns = 3, flipped = true, straighten = -7.5f, crop = CropRect(0.1f, 0.2f, 0.8f, 0.9f),
            aspect = CropAspect.Square, filter = Filter.Golden,
            adjustments = Adjustments(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f),
            markup = listOf(
                Mark.Stroke(listOf(0.1f, 0.2f, 0.3f, 0.4f), -123, 0.01f, highlighter = true),
                Mark.Label(0.5f, 0.6f, "H\u00e9llo \ud83d\ude42", 456, 0.06f, 90f, mirrored = true),
            ),
        )
        assertEquals(edits, decodeEdits(encodeEdits(edits)!!))
        assertEquals(Edits(), decodeEdits(encodeEdits(Edits())!!))
    }

    @Test
    fun tooMuchOrDamagedIsLetGo() {
        val endless = Edits(markup = listOf(Mark.Stroke(List(100_000) { 0.5f }, 0, 0.01f, false)))
        assertNull(encodeEdits(endless))
        assertNull(decodeEdits(byteArrayOf(1, 2, 3)))
    }
}
