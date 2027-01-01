package app.roll.gallery.data

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPlacingTest {
    private val w = 400f
    private val h = 300f

    private fun Placing.at(x: Float, y: Float) = x(x, y) to y(x, y)

    private fun assertAt(x: Float, y: Float, actual: Pair<Float, Float>) {
        assertEquals(x, actual.first, 0.05f)
        assertEquals(y, actual.second, 0.05f)
    }

    @Test
    fun turnsAndMirrors() {
        assertAt(0f, 0f, placing(Edits(), w, h, w, h).at(0f, 0f))
        // A quarter clockwise, the top left corner goes to the top right.
        assertAt(300f, 0f, placing(Edits(quarterTurns = 1), w, h, h, w).at(0f, 0f))
        assertAt(300f, 400f, placing(Edits(quarterTurns = 1), w, h, h, w).at(400f, 0f))
        assertAt(400f, 300f, placing(Edits(quarterTurns = 2), w, h, w, h).at(0f, 0f))
        assertAt(0f, 400f, placing(Edits(quarterTurns = 3), w, h, h, w).at(0f, 0f))
        assertAt(400f, 0f, placing(Edits(flipped = true), w, h, w, h).at(0f, 0f))
        assertAt(0f, 0f, placing(Edits(quarterTurns = 1, flipped = true), w, h, h, w).at(0f, 0f))
    }

    @Test
    fun cropsAndEnlarges() {
        val crop = Edits(crop = CropRect(0.25f, 0.5f, 0.75f, 1f))
        val at = placing(crop, w, h, 400f, 300f)
        assertAt(0f, 0f, at.at(100f, 150f))
        assertAt(400f, 300f, at.at(300f, 300f))
        assertEquals(2f, at.scale, 0.001f)
    }

    @Test
    fun straightensClockwiseAboutTheMiddle() {
        val at = placing(Edits(straighten = 30f), w, h, w, h)
        assertAt(200f, 150f, at.at(200f, 150f))
        // What was to the right of the middle goes down.
        assertTrue(at.at(300f, 150f).second > 150f)
        assertEquals(straightenScale(w, h, 30f), at.scale, 0.001f)
    }

    @Test
    fun undoing() {
        val at = placing(Edits(3, true, 12f, CropRect(0.1f, 0.2f, 0.8f, 0.9f)), w, h, 640f, 480f)
        val (x, y) = at.at(123f, 45f)
        assertAt(123f, 45f, at.undone().at(x, y))
    }

    /** Drawn at one stage of editing, a mark is over the same spot of the photo at any other. */
    @Test
    fun marksStayOnWhatTheyCover() {
        val before = Edits(quarterTurns = 1, crop = CropRect(0.2f, 0.1f, 0.9f, 0.8f))
        val drawnOn = placing(before, w, h, 600f, 900f)
        val mark = Mark.Stroke(listOf(0.5f, 0.25f, 0.6f, 0.3f), 0, 0.1f, false).ontoPhoto(drawnOn, w, h, 600f, 900f) as Mark.Stroke
        // The spot of the photo that was under the pen.
        val spot = drawnOn.undone().at(300f, 225f)
        assertAt(spot.first, spot.second, mark.points[0] * w to mark.points[1] * h)
        // A tenth of the shorter side, in the photo's own size.
        assertEquals(60f, mark.width * h * drawnOn.scale, 0.01f)
    }

    private fun label(edits: Edits, outW: Float, outH: Float) =
        Mark.Label(0.5f, 0.5f, "hi", 0, 0.1f).ontoPhoto(placing(edits, w, h, outW, outH), w, h, outW, outH) as Mark.Label

    private fun drawn(label: Mark.Label, edits: Edits, outW: Float, outH: Float): Placing {
        val placing = placing(edits, w, h, outW, outH)
        return labelPlacing(label, placing, w, h, textWidth = 80f, textSize = label.size * h * placing.scale)
    }

    @Test
    fun textIsDrawnAsItWasPlaced() {
        for (edits in listOf(Edits(), Edits(flipped = true), Edits(quarterTurns = 1), Edits(quarterTurns = 3, flipped = true), Edits(straighten = -20f))) {
            val (outW, outH) = if (edits.quarterTurns % 2 == 0) w to h else h to w
            val at = drawn(label(edits, outW, outH), edits, outW, outH)
            // Upright and the right way round where it was tapped.
            assertAt(outW / 2, outH / 2, at.at(0f, 0f))
            assertAt(outW / 2 + 80f, outH / 2, at.at(80f, 0f))
            assertAt(outW / 2, outH / 2 + 10f, at.at(0f, 10f))
        }
    }

    @Test
    fun textTurnsWithThePhotoButIsNeverBackwards() {
        val label = label(Edits(), w, h)
        val turned = drawn(label, Edits(quarterTurns = 1), h, w)
        // Starts at the middle and runs downwards.
        assertAt(150f, 200f, turned.at(0f, 0f))
        assertAt(150f, 280f, turned.at(80f, 0f))
        val mirrored = drawn(label, Edits(flipped = true), w, h)
        assertFalse(mirrored.mirrors)
        // Over the same space, now to the left of the middle, still read from left to right.
        assertAt(120f, 150f, mirrored.at(0f, 0f))
        assertAt(200f, 150f, mirrored.at(80f, 0f))
        assertTrue(abs(mirrored.scale - 1f) < 0.001f)
    }
}
