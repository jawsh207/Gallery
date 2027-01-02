package app.roll.gallery.recognition

import app.roll.gallery.data.foldCase

/**
 * A person: a group of faces that look like the same someone. [id] is set once they've been
 * named, tagged or corrected (see [PeopleEdits]); [key] identifies them while the app is open:
 * their id, or for someone only grouped automatically, their first face's key ("photo#index").
 * [cover] is their clearest face, used for the round picture, in photo [coverPhoto].
 */
data class Person(
    val key: String,
    val id: String?,
    val name: String?,
    val faceKeys: List<String>,
    val photoIds: Set<Long>,
    val coverPhoto: Long,
    val cover: StoredFace,
)

/** How alike a face must be to one marked "not a person" to be left out with it (the same pet again). */
const val LIKE_NOT_A_PERSON = 0.5f

/**
 * Everyone in [faces] (by photo id), with the corrections in [edits] applied. Tagged faces start
 * their person, even while their photo is in the trash or gone; faces marked not a person, faces like them, and faces the scan took for an
 * animal's are left out unless tagged; the rest are grouped by [groupFaces], kept away from
 * anyone they were said not to be. A group is a person if it has an id (it was tagged) or
 * appears in at least [minPhotos] photos. Named people come first, then the rest by how many
 * photos they're in.
 */
fun buildPeople(faces: Map<Long, FaceEntry>, edits: PeopleEdits = PeopleEdits(), minPhotos: Int = 3): List<Person> {
    val tagOf = HashMap<String, String>()
    // Later tags win, so a face tagged twice belongs to the person it was tagged as last.
    val remembered = HashMap<String, MutableList<FloatArray>>()
    for (tag in edits.tags) {
        val key = resolveMark(faces, tag.face)
        if (key != null) tagOf[key] = tag.personId else remembered.getOrPut(tag.personId) { ArrayList() } += tag.face.embedding
    }
    val notThem = HashMap<String, MutableSet<String>>()
    for (tag in edits.notThem) resolveMark(faces, tag.face)?.let { notThem.getOrPut(it) { HashSet() } += tag.personId }
    val nobody = edits.nobody.mapNotNullTo(HashSet()) { resolveMark(faces, it) }
    val refs = ArrayList<FaceRef>()
    val tagged = HashMap<String, MutableList<FaceRef>>()
    for (entry in faces.values) entry.faces.forEachIndexed { i, face ->
        val ref = FaceRef(entry.id, i, face.embedding)
        val id = tagOf[ref.key]
        when {
            id != null -> tagged.getOrPut(id) { ArrayList() } += ref
            face.animal || ref.key in nobody -> {}
            edits.nobody.any { similarity(face.embedding, it.embedding) >= LIKE_NOT_A_PERSON } -> {}
            else -> refs += ref
        }
    }
    val people = groupFaces(refs, tagged, notThem, remembered = remembered).mapNotNull { group ->
        val keys = group.faces.map { it.key }
        val photos = group.faces.mapTo(LinkedHashSet()) { it.photoId }
        if (group.id == null && photos.size < minPhotos) return@mapNotNull null
        // The biggest face is usually the clearest.
        val best = group.faces.maxBy { ref -> faces.getValue(ref.photoId).faces[ref.index].let { it.width * it.height } }
        Person(
            key = group.id ?: keys.first(),
            id = group.id,
            name = group.id?.let { edits.names[it] },
            faceKeys = keys,
            photoIds = photos,
            coverPhoto = best.photoId,
            cover = faces.getValue(best.photoId).faces[best.index],
        )
    }
    return people.sortedWith(compareBy<Person> { it.name == null }.thenByDescending { it.photoIds.size })
}

/**
 * The person [key] names in [people]. Someone only grouped automatically goes by their first
 * face, which changes as more of their photos are looked at, so a key also finds whoever that
 * face belongs to now.
 */
fun findPerson(people: List<Person>, key: String): Person? =
    people.firstOrNull { it.key == key } ?: people.firstOrNull { key in it.faceKeys }

/** What became of one face in a photo, for tagging the faces in a photo one by one. */
sealed interface FaceState {
    /** Grouped with [person]; [tagged] if someone tagged it so. */
    data class InPerson(val person: Person, val tagged: Boolean) : FaceState
    /** Someone said it isn't a person, or it looks like one they said that of. */
    data object NotAPerson : FaceState
    /** The scan took it for an animal's face. */
    data object Animal : FaceState
    /** Not in anyone: someone seen in too few photos so far. */
    data object Unsorted : FaceState
}

/** Each face found in photo [photoId], in order, with what became of it. */
fun facesInPhoto(photoId: Long, faces: Map<Long, FaceEntry>, people: List<Person>, edits: PeopleEdits): List<Pair<StoredFace, FaceState>> {
    val entry = faces[photoId] ?: return emptyList()
    val taggedKeys = edits.tags.filter { it.face.photoId == photoId }.mapNotNullTo(HashSet()) { resolveMark(faces, it.face) }
    val nobody = edits.nobody.filter { it.photoId == photoId }.mapNotNullTo(HashSet()) { resolveMark(faces, it) }
    return entry.faces.mapIndexed { i, face ->
        val key = "$photoId#$i"
        val person = people.firstOrNull { key in it.faceKeys }
        face to when {
            person != null -> FaceState.InPerson(person, key in taggedKeys)
            key in nobody || edits.nobody.any { similarity(face.embedding, it.embedding) >= LIKE_NOT_A_PERSON } -> FaceState.NotAPerson
            face.animal -> FaceState.Animal
            else -> FaceState.Unsorted
        }
    }
}

/**
 * Each photo's searchable words: the text read in it ([text], already lower-case) plus the
 * names of the people in it, lower-cased.
 */
fun searchableText(text: Map<Long, String>, people: List<Person>): Map<Long, String> {
    if (people.none { it.name != null }) return text
    val out = HashMap(text)
    for (person in people) {
        val name = person.name?.let(::foldCase) ?: continue
        for (id in person.photoIds) out[id] = (out[id]?.let { "$it\n" } ?: "") + name
    }
    return out
}
