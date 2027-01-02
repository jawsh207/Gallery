package app.roll.gallery.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeopleEditsTest {
    private val alice = normalized(floatArrayOf(1f, 0f, 0f))
    private val bob = normalized(floatArrayOf(0f, 1f, 0f))
    private fun face(embedding: FloatArray) = StoredFace(0f, 0f, 0.1f, 0.1f, embedding)
    private val faces = mapOf(1L to FaceEntry(1, 0, listOf(face(alice), face(bob))))

    @Test
    fun editsRoundTrip() {
        val edits = PeopleEdits(
            tags = listOf(FaceTag(FaceMark(1, alice), "p1")),
            names = mapOf("p1" to "Alice\tSmith"),
            notThem = listOf(FaceTag(FaceMark(1, bob), "p1")),
            nobody = listOf(FaceMark(2, bob)),
        )
        val back = parseEdits(formatEdits(edits))
        assertEquals(edits.copy(names = mapOf("p1" to "Alice Smith")), back)
        assertEquals(PeopleEdits(), parseEdits("tag\tx\tAAAA\tp1\nnonsense\n"))
    }

    @Test
    fun facesAreFoundAgainByFingerprint() {
        assertEquals("1#1", resolveMark(faces, FaceMark(1, bob)))
        // The photo was edited and its faces came out in the other order.
        val swapped = mapOf(1L to FaceEntry(1, 5, listOf(face(bob), face(alice))))
        assertEquals("1#0", resolveMark(swapped, FaceMark(1, bob)))
        assertNull(resolveMark(faces, FaceMark(1, normalized(floatArrayOf(0f, 0f, 1f)))))
        assertNull(resolveMark(faces, FaceMark(9, bob)))
    }

    @Test
    fun taggingReplacesWhatWasSaidBefore() {
        val mark = FaceMark(1, bob)
        val nobody = markNotAPerson(PeopleEdits(), listOf(mark))
        val tagged = tagFaces(nobody, listOf(mark), "p1")
        assertEquals(emptyList<FaceMark>(), tagged.nobody)
        assertEquals(listOf(FaceTag(mark, "p1")), tagged.tags)
        assertEquals(PeopleEdits(), untagFaces(tagged, listOf(mark)))
    }

    @Test
    fun oldNamesAreTakenOver() {
        val (edits, left) = migrateNames(PeopleEdits(), faces, mapOf("1#1" to "Bob", "9#0" to "Gone"))
        assertEquals(mapOf("9#0" to "Gone"), left)
        val bobs = buildPeople(faces, edits).single { it.name == "Bob" }
        assertEquals(listOf("1#1"), bobs.faceKeys)
    }

    @Test
    fun newIdsDontClash() {
        val edits = PeopleEdits(names = mapOf("p5" to "A", "p6" to "B"))
        assertEquals("p7", newPersonId(edits, now = 5))
    }

    @Test
    fun movingSomeoneTheirFirstFaceIsNotTakenForThem() {
        val many = (1L..4L).associateWith { FaceEntry(it, 0, listOf(face(alice))) } +
            (11L..13L).associateWith { FaceEntry(it, 0, listOf(face(bob))) }
        val (a, b) = buildPeople(many)
        assertEquals("1#0", a.key)
        // Photo 1, which an unnamed person goes by, is moved to the other one.
        val (edits, key) = moveToPerson(PeopleEdits(), many, a, setOf(1L), b, "")
        val after = buildPeople(many, edits)
        assertEquals(setOf(2L, 3L, 4L), findPerson(after, key!!)?.photoIds)
        assertEquals(setOf(1L, 11L, 12L, 13L), findPerson(after, "11#0")?.photoIds)
        // With every photo moved, nobody is left to show.
        assertNull(moveToPerson(PeopleEdits(), many, a, a.photoIds, null, "Alice").second)
    }

    /** Six photos of the same person, one face in each. */
    private val six = (1L..6L).associateWith { FaceEntry(it, 0, listOf(face(alice))) }

    @Test
    fun aNameStaysWhenTheTaggedPhotosGo() {
        val edits = PeopleEdits(tags = listOf(FaceTag(FaceMark(1, alice), "p1")), names = mapOf("p1" to "Alice"))
        assertEquals(listOf("Alice" to 5), buildPeople(six - 1L, edits).map { it.name to it.photoIds.size })
        // Nobody is left to show once all their photos are gone.
        assertEquals(emptyList<Person>(), buildPeople(emptyMap(), edits))
    }

    @Test
    fun aNameStaysWhenTheTaggedFacesAreTakenOut() {
        val edits = PeopleEdits(tags = listOf(FaceTag(FaceMark(1, alice), "p1")), names = mapOf("p1" to "Alice"))
        val person = buildPeople(six, edits).single()
        val (removed, id) = removeFromPerson(edits, six, person, setOf(1))
        assertEquals("p1", id)
        assertEquals((2L..6L).toSet(), buildPeople(six, removed).single { it.name == "Alice" }.photoIds)
        val (moved, _) = moveToPerson(edits, six, person, setOf(1), null, "Bob")
        assertEquals((2L..6L).toSet(), buildPeople(six, moved).single { it.name == "Alice" }.photoIds)
        assertEquals(setOf(1L), buildPeople(six, moved).single { it.name == "Bob" }.photoIds)
    }
}
