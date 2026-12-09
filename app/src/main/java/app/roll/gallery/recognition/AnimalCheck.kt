package app.roll.gallery.recognition

import android.graphics.Bitmap
import kotlin.math.roundToInt

/** Phrases for a person's face, which a face crop is compared against. */
val PERSON_FACE_PHRASES = listOf("a photo of a person's face", "a close-up of a human face", "a portrait of a person")

/** Phrases for an animal's face, which the face finder sometimes takes for a person's. */
val ANIMAL_FACE_PHRASES = listOf("a photo of a dog's face", "a photo of a cat's face", "a close-up of a pet", "a photo of an animal")

/**
 * Whether a face crop's description fingerprint ([crop]) is more like an animal's face than a
 * person's: its best match among [animals] beats its best among [people] by at least [margin].
 * The margin leans towards keeping faces, since a person wrongly left out of People is worse
 * than a pet wrongly let in (which can be marked "Not a person").
 */
fun looksLikeAnimal(crop: FloatArray, people: List<FloatArray>, animals: List<FloatArray>, margin: Float = 0.01f): Boolean {
    if (people.isEmpty() || animals.isEmpty()) return false
    val person = people.maxOf { similarity(crop, it) }
    val animal = animals.maxOf { similarity(crop, it) }
    return animal >= person + margin
}

/**
 * The square to cut around a face to show the description model: the face's box (fractions of
 * the photo) grown to [grow] times its longer side, so ears and snout are in, kept inside the
 * [width] × [height] photo. Returns left, top and side in pixels.
 */
fun faceCropSquare(face: StoredFace, width: Int, height: Int, grow: Float = 1.6f): Triple<Int, Int, Int> {
    val cx = (face.left + face.width / 2) * width
    val cy = (face.top + face.height / 2) * height
    val side = (maxOf(face.width * width, face.height * height) * grow).roundToInt().coerceIn(1, minOf(width, height))
    val x = (cx - side / 2f).roundToInt().coerceIn(0, width - side)
    val y = (cy - side / 2f).roundToInt().coerceIn(0, height - side)
    return Triple(x, y, side)
}

/**
 * Checks the faces the finder found for animals (Gallery Plus): the finder sometimes takes a
 * dog's or cat's face for a person's. Each face is cut out with some room around it and shown to
 * the description model (TinyCLIP), and compared with phrases for a person's face and for an
 * animal's. [image] does the looking; the phrases' fingerprints are worked out once by [text].
 */
class AnimalCheck(private val image: ImageDescriber, text: TextDescriber) {
    private val people = PERSON_FACE_PHRASES.map(text::describe)
    private val animals = ANIMAL_FACE_PHRASES.map(text::describe)

    /** [faces] (found in [bitmap]) with each animal's face marked; a face that can't be checked is left as it was. */
    fun mark(bitmap: Bitmap, faces: List<StoredFace>): List<StoredFace> = faces.map { face ->
        runCatching {
            val (x, y, side) = faceCropSquare(face, bitmap.width, bitmap.height)
            val crop = Bitmap.createBitmap(bitmap, x, y, side, side)
            val fingerprint = try {
                image.describe(crop)
            } finally {
                if (crop !== bitmap) crop.recycle()
            }
            face.copy(animal = looksLikeAnimal(fingerprint, people, animals))
        }.getOrDefault(face)
    }
}
