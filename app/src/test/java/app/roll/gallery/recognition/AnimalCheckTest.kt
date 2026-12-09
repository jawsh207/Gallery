package app.roll.gallery.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

class AnimalCheckTest {
    private val person = normalized(floatArrayOf(1f, 0f))
    private val animal = normalized(floatArrayOf(0f, 1f))

    @Test
    fun animalOnlyWhenClearlyCloser() {
        assertEquals(true, looksLikeAnimal(normalized(floatArrayOf(0.2f, 1f)), listOf(person), listOf(animal)))
        assertEquals(false, looksLikeAnimal(normalized(floatArrayOf(1f, 0.2f)), listOf(person), listOf(animal)))
        // A tie stays a person.
        assertEquals(false, looksLikeAnimal(normalized(floatArrayOf(1f, 1f)), listOf(person), listOf(animal)))
        assertEquals(false, looksLikeAnimal(animal, emptyList(), listOf(animal)))
    }

    @Test
    fun cropsStayInsideThePhoto() {
        val face = StoredFace(0.9f, 0.9f, 0.2f, 0.2f, floatArrayOf(1f))
        val (x, y, side) = faceCropSquare(face, 1000, 500)
        assertEquals(true, x >= 0 && y >= 0 && x + side <= 1000 && y + side <= 500)
        val middle = faceCropSquare(StoredFace(0.4f, 0.4f, 0.2f, 0.2f, floatArrayOf(1f)), 1000, 1000)
        assertEquals(Triple(340, 340, 320), middle)
    }
}
