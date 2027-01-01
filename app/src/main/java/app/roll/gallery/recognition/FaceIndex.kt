package app.roll.gallery.recognition

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * One face found in a photo, as kept in the index: its box as fractions of the photo's width and
 * height (so it fits any size of the photo), and its fingerprint. [animal] marks a face the
 * finder saw that the description model thinks is an animal's (a dog or cat); it's kept, so the
 * faces in a photo keep their places, but it isn't put into People unless someone tags it.
 */
data class StoredFace(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val embedding: FloatArray,
    val animal: Boolean = false,
) {
    override fun equals(other: Any?): Boolean =
        other is StoredFace && left == other.left && top == other.top && width == other.width &&
            height == other.height && animal == other.animal && embedding.contentEquals(other.embedding)

    override fun hashCode(): Int = listOf(left, top, width, height, animal).hashCode() * 31 + embedding.contentHashCode()
}

/**
 * The faces found in one photo (none is fine), and the change time it was looked at.
 * [checked] says whether its faces were checked for animals; photos looked at before that check
 * existed are looked at again once, so pets already found are caught.
 */
data class FaceEntry(val id: Long, val modifiedAt: Long, val faces: List<StoredFace>, val checked: Boolean = true)

/**
 * One entry as a line of the faces file: id, change time, each face as
 * "left,top,width,height:fingerprint" (with ":a" after an animal's), then "c" if its faces were
 * checked for animals.
 */
fun formatFaceLine(entry: FaceEntry): String = buildString {
    append(entry.id).append('\t').append(entry.modifiedAt).append('\t')
    entry.faces.joinTo(this, " ") { f ->
        String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f:%s", f.left, f.top, f.width, f.height, encodeEmbedding(f.embedding)) +
            if (f.animal) ":a" else ""
    }
    // A photo with no faces has nothing to check, so it never needs the mark.
    if (entry.checked && entry.faces.isNotEmpty()) append("\tc")
}

/**
 * The entry a line of the faces file holds, or null if the line is damaged. Damaged faces are
 * skipped. Lines from before the animal check have no "c"; a photo with no faces has nothing to
 * check, so it counts as checked.
 */
fun parseFaceLine(line: String): FaceEntry? {
    val parts = line.split('\t', limit = 4)
    if (parts.size < 2) return null
    val id = parts[0].toLongOrNull() ?: return null
    val modified = parts[1].toLongOrNull() ?: return null
    val faces = parts.getOrElse(2) { "" }.split(' ').filter { it.isNotBlank() }.mapNotNull { text ->
        // Fingerprints are base64, which never contains ':'.
        val pieces = text.split(':')
        if (pieces.size < 2) return@mapNotNull null
        val numbers = pieces[0].split(',').mapNotNull { it.toFloatOrNull() }
        val embedding = decodeEmbedding(pieces[1]) ?: return@mapNotNull null
        if (numbers.size != 4) null else StoredFace(numbers[0], numbers[1], numbers[2], numbers[3], embedding, animal = pieces.getOrNull(2) == "a")
    }
    return FaceEntry(id, modified, faces, checked = faces.isEmpty() || parts.getOrNull(3) == "c")
}

/**
 * The faces found in photos, in one file in Gallery's private storage, so people
 * can be grouped without looking at photos again. Works like [TextIndex]: photos with no faces
 * are listed too, edited photos are looked at again, later lines win. Only boxes and
 * fingerprints are kept, never pictures of faces.
 */
class FaceIndex(context: Context) {
    private val file = File(context.filesDir, "faces_index.tsv")

    /** Everything found so far, by photo id. */
    fun load(): Map<Long, FaceEntry> {
        if (!file.exists()) return emptyMap()
        val entries = HashMap<Long, FaceEntry>()
        file.forEachLine { line -> parseFaceLine(line)?.let { entries[it.id] = it } }
        return entries
    }

    /** Follows the file as more faces are added to it, without reading it all again. */
    fun tail(): IndexTail = IndexTail(file)

    /** Adds [entries] to the end of the file. */
    fun append(entries: List<FaceEntry>) {
        if (entries.isEmpty()) return
        file.appendLines(entries.joinToString("") { formatFaceLine(it) + "\n" })
    }

    /** Replaces the whole file with [entries]. */
    fun rewrite(entries: Collection<FaceEntry>) {
        val temp = File(file.parentFile, file.name + ".new")
        temp.writeText(entries.joinToString("") { formatFaceLine(it) + "\n" })
        temp.renameTo(file)
    }

    /** Deletes everything found, for when finding people is turned off. */
    fun clear() {
        file.delete()
    }
}

/**
 * The names given to people before tagging existed, kept by one of their faces' keys
 * ("photo#index"). Only read now: [PeopleEditsStore] takes them over (see [migrateNames]) and
 * this file is then emptied of the ones it took.
 */
class PeopleNames(context: Context) {
    private val file = File(context.filesDir, "people_names.tsv")

    /** Every name still waiting to be taken over, by face key. */
    fun load(): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return file.readLines().mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size == 2 && parts[1].isNotBlank()) parts[0] to parts[1] else null
        }.toMap()
    }

    /** Keeps only [names] (face key to name); deletes the file when there are none left. */
    fun save(names: Map<String, String>) {
        if (names.isEmpty()) {
            file.delete()
            return
        }
        file.writeText(names.entries.joinToString("") { (key, name) -> "$key\t${name.replace('\t', ' ').replace('\n', ' ')}\n" })
    }
}
