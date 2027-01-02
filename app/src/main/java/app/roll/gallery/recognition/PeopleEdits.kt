package app.roll.gallery.recognition

import android.content.Context
import java.io.File

/**
 * The corrections someone has made to People, and the rules for making them.
 * Grouping is automatic and redone as photos are looked at, so corrections are kept apart from
 * it and applied each time people are worked out (see [buildPeople]).
 *
 * A face is remembered by its photo and its fingerprint rather than by its place in the list of
 * the photo's faces, because that place can change when a photo is edited and looked at again;
 * the fingerprint of the same face comes out nearly the same, so it's found again (see
 * [resolveMark]).
 */

/** A face someone picked out: in photo [photoId], the face with this fingerprint. */
data class FaceMark(val photoId: Long, val embedding: FloatArray) {
    override fun equals(other: Any?): Boolean = other is FaceMark && photoId == other.photoId && embedding.contentEquals(other.embedding)
    override fun hashCode(): Int = photoId.hashCode() * 31 + embedding.contentHashCode()
}

/** A face and a person: tagged as them, or (in [PeopleEdits.notThem]) said not to be them. */
data class FaceTag(val face: FaceMark, val personId: String)

/**
 * Every correction: [tags] put faces with a person (several faces in one photo can each be
 * tagged); [names] are people's names by their id; [notThem] keeps a face away from a person;
 * [nobody] are faces that aren't a person at all, and faces that look like them are left out too.
 */
data class PeopleEdits(
    val tags: List<FaceTag> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val notThem: List<FaceTag> = emptyList(),
    val nobody: List<FaceMark> = emptyList(),
)

/** How alike a face must be to a remembered one to be taken as the same face found again. */
const val SAME_FACE = 0.8f

/** The key ("photo#index") of the face in [faces] that [mark] picks out, or null if the photo has no such face now. */
fun resolveMark(faces: Map<Long, FaceEntry>, mark: FaceMark): String? {
    val entry = faces[mark.photoId] ?: return null
    var best = -1
    var bestScore = SAME_FACE
    entry.faces.forEachIndexed { i, face ->
        val s = similarity(face.embedding, mark.embedding)
        if (s >= bestScore) {
            bestScore = s
            best = i
        }
    }
    return if (best < 0) null else "${mark.photoId}#$best"
}

/** The face with key [faceKey] ("photo#index") as a [FaceMark], or null if there's no such face. */
fun markOf(faces: Map<Long, FaceEntry>, faceKey: String): FaceMark? {
    val photo = faceKey.substringBefore('#').toLongOrNull() ?: return null
    val index = faceKey.substringAfter('#').toIntOrNull() ?: return null
    val face = faces[photo]?.faces?.getOrNull(index) ?: return null
    return FaceMark(photo, face.embedding)
}

/** A new person id, made from the time ([now]) and unlike any id [edits] already uses. */
fun newPersonId(edits: PeopleEdits, now: Long = System.currentTimeMillis()): String {
    val taken = edits.tags.mapTo(HashSet()) { it.personId } + edits.names.keys + edits.notThem.map { it.personId }
    var n = now
    while ("p$n" in taken) n++
    return "p$n"
}

/** [edits] without anything said about [marks]: their tags, "not them"s and "not a person"s. */
private fun PeopleEdits.forget(marks: Collection<FaceMark>): PeopleEdits {
    val set = marks.toSet()
    return copy(tags = tags.filter { it.face !in set }, notThem = notThem.filter { it.face !in set }, nobody = nobody.filter { it !in set })
}

/**
 * Makes sure [person] has an id, so corrections can refer to them. A person grouped only
 * automatically has none; they get one by tagging the faces most like the group's average (up
 * to [ANCHORS]), which holds the group together where it is without fixing every face in it.
 * Returns the edits and the person's id.
 */
fun ensureId(edits: PeopleEdits, faces: Map<Long, FaceEntry>, person: Person): Pair<PeopleEdits, String> {
    person.id?.let { return edits to it }
    val id = newPersonId(edits)
    val marks = person.faceKeys.mapNotNull { markOf(faces, it) }
    if (marks.isEmpty()) return edits to id
    val centre = normalized(FloatArray(marks.first().embedding.size).also { sum ->
        for (m in marks) for (i in sum.indices) sum[i] += m.embedding[i]
    })
    val anchors = marks.sortedByDescending { similarity(it.embedding, centre) }.take(ANCHORS)
    return edits.copy(tags = edits.tags + anchors.map { FaceTag(it, id) }) to id
}

/**
 * [edits] with [person] ([id]) held together by the faces they [kept], if every face that did it has
 * just been taken out. Without one their name would go with them, as nothing would say who the rest
 * are.
 */
private fun holdTogether(edits: PeopleEdits, faces: Map<Long, FaceEntry>, person: Person, kept: List<String>, id: String): PeopleEdits {
    if (kept.isEmpty() || edits.tags.any { it.personId == id }) return edits
    val (held, made) = ensureId(edits, faces, person.copy(id = null, faceKeys = kept))
    return held.copy(tags = held.tags.map { if (it.personId == made) it.copy(personId = id) else it })
}

/** How many faces hold an automatically grouped person in place once they're named or corrected. */
const val ANCHORS = 5

/** Names [person] [name] (blank takes the name away). Returns the edits and the person's id. */
fun renamePerson(edits: PeopleEdits, faces: Map<Long, FaceEntry>, person: Person, name: String): Pair<PeopleEdits, String> {
    val (withId, id) = ensureId(edits, faces, person)
    val names = if (name.isBlank()) withId.names - id else withId.names + (id to name.trim())
    return withId.copy(names = names) to id
}

/** Tags [marks] as person [personId], replacing anything said about them before. */
fun tagFaces(edits: PeopleEdits, marks: Collection<FaceMark>, personId: String): PeopleEdits {
    val cleared = edits.forget(marks)
    return cleared.copy(tags = cleared.tags + marks.map { FaceTag(it, personId) })
}

/** Tags [marks] as a new person called [name]. Returns the edits and the new person's id. */
fun tagAsNewPerson(edits: PeopleEdits, marks: Collection<FaceMark>, name: String): Pair<PeopleEdits, String> {
    val id = newPersonId(edits)
    val tagged = tagFaces(edits, marks, id)
    return (if (name.isBlank()) tagged else tagged.copy(names = tagged.names + (id to name.trim()))) to id
}

/** Says [marks] aren't a person at all, so they and faces like them stay out of People. */
fun markNotAPerson(edits: PeopleEdits, marks: Collection<FaceMark>): PeopleEdits {
    val cleared = edits.forget(marks)
    return cleared.copy(nobody = cleared.nobody + marks)
}

/** Takes back everything said about [marks], so they're grouped automatically again. */
fun untagFaces(edits: PeopleEdits, marks: Collection<FaceMark>): PeopleEdits = edits.forget(marks)

/**
 * Says [person]'s faces in [photoIds] aren't them: those faces lose any tag and are kept away
 * from this person from now on, so they're grouped with someone else or no one. Returns the
 * edits and the person's id.
 */
fun removeFromPerson(edits: PeopleEdits, faces: Map<Long, FaceEntry>, person: Person, photoIds: Set<Long>): Pair<PeopleEdits, String> {
    val (removed, kept) = person.faceKeys.partition { it.substringBefore('#').toLongOrNull() in photoIds }
    val (withId, id) = ensureId(edits, faces, if (kept.isEmpty()) person else person.copy(faceKeys = kept))
    val marks = removed.mapNotNull { markOf(faces, it) }.toSet()
    val tags = withId.tags.filterNot { it.face in marks && it.personId == id }
    val corrected = withId.copy(tags = tags, notThem = withId.notThem + marks.map { FaceTag(it, id) })
    return holdTogether(corrected, faces, person, kept, id) to id
}

/**
 * Moves [person]'s faces in [photoIds] to [target], or, when that's null, to someone new called
 * [newName]. [person] gets an id from the faces they keep: someone only grouped automatically goes
 * by their first face, and if that's one that moved they'd be taken for [target]. Returns the edits
 * and [person]'s id, or null when they keep no faces.
 */
fun moveToPerson(
    edits: PeopleEdits,
    faces: Map<Long, FaceEntry>,
    person: Person,
    photoIds: Set<Long>,
    target: Person?,
    newName: String,
): Pair<PeopleEdits, String?> {
    val (moved, kept) = person.faceKeys.partition { it.substringBefore('#').toLongOrNull() in photoIds }
    val (withPerson, id) = if (kept.isEmpty()) edits to null else ensureId(edits, faces, person.copy(faceKeys = kept))
    val marks = moved.mapNotNull { markOf(faces, it) }
    val done = if (target == null) {
        tagAsNewPerson(withPerson, marks, newName).first
    } else {
        val (withTarget, targetId) = ensureId(withPerson, faces, target)
        tagFaces(withTarget, marks, targetId)
    }
    return (if (id == null) done else holdTogether(done, faces, person, kept, id)) to id
}

/**
 * Joins [from] into [into]: every face of [from] is tagged as [into], and [into] keeps its name,
 * or takes [from]'s if it has none. Returns the edits and [into]'s id.
 */
fun mergePeople(edits: PeopleEdits, faces: Map<Long, FaceEntry>, from: Person, into: Person): Pair<PeopleEdits, String> {
    val (withInto, id) = ensureId(edits, faces, into)
    val marks = from.faceKeys.mapNotNull { markOf(faces, it) }
    var merged = tagFaces(withInto, marks, id)
    // Faces tagged as [from] that aren't in its group right now move too.
    from.id?.let { old ->
        merged = merged.copy(
            tags = merged.tags.map { if (it.personId == old) it.copy(personId = id) else it },
            names = merged.names - old,
            notThem = merged.notThem.map { if (it.personId == old) it.copy(personId = id) else it },
        )
    }
    val name = into.name ?: from.name
    if (name != null) merged = merged.copy(names = merged.names + (id to name))
    return merged to id
}

/**
 * Takes over names saved before tagging existed ([old], by face key): each becomes a tag on that
 * face, and faces with the same name become the same person. Names whose face can't be found
 * (finding people is off, or the photo hasn't been looked at again) are returned to keep for later.
 */
fun migrateNames(edits: PeopleEdits, faces: Map<Long, FaceEntry>, old: Map<String, String>): Pair<PeopleEdits, Map<String, String>> {
    if (old.isEmpty()) return edits to old
    var out = edits
    val left = LinkedHashMap<String, String>()
    for ((key, name) in old) {
        val mark = markOf(faces, key)
        if (mark == null) {
            left[key] = name
            continue
        }
        val id = out.names.entries.firstOrNull { it.value == name }?.key ?: "n$key"
        out = tagFaces(out, listOf(mark), id).let { it.copy(names = it.names + (id to name)) }
    }
    return out to left
}

/**
 * The edits as lines of text: "name id name", "tag photo fingerprint id", "not photo fingerprint
 * id" and "nobody photo fingerprint", separated by tabs.
 */
fun formatEdits(edits: PeopleEdits): String = buildString {
    fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ')
    for ((id, name) in edits.names) append("name\t").append(clean(id)).append('\t').append(clean(name)).append('\n')
    for (t in edits.tags) append("tag\t").append(t.face.photoId).append('\t').append(encodeEmbedding(t.face.embedding)).append('\t').append(clean(t.personId)).append('\n')
    for (t in edits.notThem) append("not\t").append(t.face.photoId).append('\t').append(encodeEmbedding(t.face.embedding)).append('\t').append(clean(t.personId)).append('\n')
    for (m in edits.nobody) append("nobody\t").append(m.photoId).append('\t').append(encodeEmbedding(m.embedding)).append('\n')
}

/** The edits [text] holds (see [formatEdits]); damaged lines are skipped. */
fun parseEdits(text: String): PeopleEdits {
    val tags = ArrayList<FaceTag>()
    val names = LinkedHashMap<String, String>()
    val notThem = ArrayList<FaceTag>()
    val nobody = ArrayList<FaceMark>()
    for (line in text.lineSequence()) {
        val p = line.split('\t')
        fun mark(): FaceMark? {
            val photo = p.getOrNull(1)?.toLongOrNull() ?: return null
            val embedding = p.getOrNull(2)?.let(::decodeEmbedding) ?: return null
            return FaceMark(photo, embedding)
        }
        when (p[0]) {
            "name" -> if (p.size >= 3 && p[2].isNotBlank()) names[p[1]] = p[2]
            "tag" -> mark()?.let { m -> p.getOrNull(3)?.takeIf { it.isNotBlank() }?.let { tags += FaceTag(m, it) } }
            "not" -> mark()?.let { m -> p.getOrNull(3)?.takeIf { it.isNotBlank() }?.let { notThem += FaceTag(m, it) } }
            "nobody" -> mark()?.let { nobody += it }
        }
    }
    return PeopleEdits(tags, names, notThem, nobody)
}

/**
 * The corrections to People, in one file in Gallery's private storage. Only fingerprints,
 * photo ids and names are kept, never pictures of faces. Kept when finding people is turned off,
 * like names always were.
 */
class PeopleEditsStore(context: Context) {
    private val file = File(context.filesDir, "people_edits.tsv")

    /** Every correction saved. */
    fun load(): PeopleEdits = if (file.exists()) parseEdits(file.readText()) else PeopleEdits()

    /** Saves [edits], replacing what was there; written beside it first so a crash can't leave half a file. */
    fun save(edits: PeopleEdits) {
        val temp = File(file.parentFile, file.name + ".new")
        temp.writeText(formatEdits(edits))
        temp.renameTo(file)
    }
}
