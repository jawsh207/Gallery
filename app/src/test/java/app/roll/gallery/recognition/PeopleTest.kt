package app.roll.gallery.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeopleTest {
    private val alice = normalized(floatArrayOf(1f, 0f, 0f))
    private val bob = normalized(floatArrayOf(0f, 1f, 0f))
    private val dog = normalized(floatArrayOf(0f, 0f, 1f))

    private fun face(embedding: FloatArray, size: Float = 0.1f, animal: Boolean = false) = StoredFace(0f, 0f, size, size, embedding, animal)

    private val faces = mapOf(
        1L to FaceEntry(1, 0, listOf(face(alice), face(bob))),
        2L to FaceEntry(2, 0, listOf(face(alice, 0.3f))),
        3L to FaceEntry(3, 0, listOf(face(alice))),
        4L to FaceEntry(4, 0, emptyList()),
    )

    private fun mark(key: String) = markOf(faces, key)!!

    @Test
    fun peopleNeedEnoughPhotosOrATag() {
        val people = buildPeople(faces)
        assertEquals(1, people.size)
        assertEquals(setOf(1L, 2L, 3L), people[0].photoIds)
        assertEquals(2L, people[0].coverPhoto) // the biggest face
        assertNull(people[0].id)
        val (edits, id) = tagAsNewPerson(PeopleEdits(), listOf(mark("1#1")), "Bob")
        val named = buildPeople(faces, edits)
        assertEquals(listOf("Bob", null), named.map { it.name })
        assertEquals(id, named[0].key)
    }

    @Test
    fun renamingGivesAnIdAndKeepsTheGroup() {
        val person = buildPeople(faces).single()
        val (edits, id) = renamePerson(PeopleEdits(), faces, person, " Alice ")
        val renamed = buildPeople(faces, edits).single()
        assertEquals("Alice", renamed.name)
        assertEquals(id, renamed.key)
        assertEquals(person.photoIds, renamed.photoIds)
        val (cleared, sameId) = renamePerson(edits, faces, renamed, "")
        assertEquals(id, sameId)
        assertNull(buildPeople(faces, cleared).single().name)
    }

    @Test
    fun severalFacesInOnePhotoCanBeTagged() {
        val (withAlice, aliceId) = tagAsNewPerson(PeopleEdits(), listOf(mark("1#0")), "Alice")
        val (both, bobId) = tagAsNewPerson(withAlice, listOf(mark("1#1")), "Bob")
        val people = buildPeople(faces, both)
        assertEquals(setOf(1L, 2L, 3L), people.single { it.id == aliceId }.photoIds)
        assertEquals(setOf(1L), people.single { it.id == bobId }.photoIds)
    }

    @Test
    fun aPersonAppearsOnceInAPhoto() {
        val twins = mapOf(1L to FaceEntry(1, 0, listOf(face(alice), face(alice))), 2L to FaceEntry(2, 0, listOf(face(alice))), 3L to FaceEntry(3, 0, listOf(face(alice))))
        val people = buildPeople(twins)
        assertEquals(listOf(listOf("1#0", "2#0", "3#0")), people.map { it.faceKeys })
    }

    @Test
    fun notThemKeepsAFaceAway() {
        val person = buildPeople(faces).single()
        val (edits, id) = removeFromPerson(PeopleEdits(), faces, person, setOf(3L))
        val after = buildPeople(faces, edits, minPhotos = 1)
        assertEquals(setOf(1L, 2L), after.single { it.id == id }.photoIds)
        // The face taken out is someone else now (on their own, as nobody else is like them).
        assertEquals(setOf(3L), after.single { it.faceKeys == listOf("3#0") }.photoIds)
    }

    @Test
    fun movingAndMerging() {
        val (edits, id) = tagAsNewPerson(PeopleEdits(), listOf(mark("1#1")), "Bob")
        val alice = buildPeople(faces, edits).single { it.id == null }
        val bob = buildPeople(faces, edits).single { it.id == id }
        val (merged, into) = mergePeople(edits, faces, from = alice, into = bob)
        assertEquals(id, into)
        val everyone = buildPeople(faces, merged)
        assertEquals(1, everyone.size)
        assertEquals("Bob", everyone.single().name)
        assertEquals(setOf(1L, 2L, 3L), everyone.single().photoIds)
    }

    @Test
    fun animalsAndNotAPersonStayOut() {
        val withDog = faces + mapOf(
            5L to FaceEntry(5, 0, listOf(face(dog, animal = true))),
            6L to FaceEntry(6, 0, listOf(face(dog))),
            7L to FaceEntry(7, 0, listOf(face(dog))),
            8L to FaceEntry(8, 0, listOf(face(dog))),
        )
        // Three photos of the dog the scan didn't catch: a "person".
        assertEquals(2, buildPeople(withDog).size)
        // Marking one as not a person takes out the ones like it too.
        val edits = markNotAPerson(PeopleEdits(), listOf(markOf(withDog, "6#0")!!))
        assertEquals(1, buildPeople(withDog, edits).size)
        val states = facesInPhoto(5, withDog, buildPeople(withDog, edits), edits).map { it.second }
        assertEquals(listOf(FaceState.NotAPerson), states)
        // A tag wins over both.
        val (tagged, id) = tagAsNewPerson(edits, listOf(markOf(withDog, "5#0")!!), "Rex")
        assertEquals(setOf(5L), buildPeople(withDog, tagged).single { it.id == id }.photoIds)
    }

    @Test
    fun facesInAPhotoSayWhoTheyAre() {
        val (edits, _) = tagAsNewPerson(PeopleEdits(), listOf(mark("1#0")), "Alice")
        val people = buildPeople(faces, edits)
        val states = facesInPhoto(1, faces, people, edits).map { it.second }
        assertEquals(true, (states[0] as FaceState.InPerson).tagged)
        assertEquals(FaceState.Unsorted, states[1])
    }

    @Test
    fun namesBecomeSearchable() {
        val (edits, _) = tagAsNewPerson(PeopleEdits(), listOf(mark("1#0")), "Alice")
        val text = searchableText(mapOf(1L to "beach"), buildPeople(faces, edits))
        assertEquals("beach\nalice", text[1L])
        assertEquals("alice", text[3L])
    }

    @Test
    fun aPersonIsStillFoundWhenTheirFirstFaceChanges() {
        val face = StoredFace(0f, 0f, 0.1f, 0.1f, floatArrayOf(1f))
        fun person(vararg faces: String) = Person(faces.first(), null, null, faces.toList(), emptySet(), 1, face)
        val now = listOf(person("7#0"), person("3#1", "9#0", "12#2"))
        // Known as 9#0 until an older photo, 3, was looked at.
        org.junit.Assert.assertEquals("3#1", findPerson(now, "9#0")?.key)
        org.junit.Assert.assertEquals("7#0", findPerson(now, "7#0")?.key)
        org.junit.Assert.assertNull(findPerson(now, "99#0"))
    }
}
