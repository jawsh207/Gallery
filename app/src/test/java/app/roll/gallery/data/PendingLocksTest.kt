package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PendingLocksTest {
    private val pending = PendingLocks<String>()

    @Test
    fun aQuestionAboutToComeUpIsNotLost() {
        // Copying can finish at any moment, also just as Gallery checks for lost answers.
        pending.asking("a")
        assertEquals(emptyList<String>(), pending.lost())
    }

    @Test
    fun aQuestionThatWasUpAndNeverAnsweredIsLost() {
        pending.asking("a")
        pending.leftFront()
        assertEquals(listOf("a"), pending.lost())
        pending.answered("a")
        assertEquals(emptyList<String>(), pending.lost())
    }

    @Test
    fun theNextPartOfAQuestionMakesItWaitAgain() {
        pending.asking("many")
        pending.leftFront()
        // Back from the first part, with the second one on its way.
        pending.asking("many")
        assertEquals(emptyList<String>(), pending.lost())
        pending.leftFront()
        assertEquals(listOf("many"), pending.lost())
    }

    @Test
    fun onlyTheLostOnesAreGivenUpOn() {
        pending.asking("old")
        pending.leftFront()
        pending.asking("new")
        assertEquals(listOf("old"), pending.lost())
    }
}
