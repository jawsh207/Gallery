package app.roll.gallery.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Unsaved edits as bytes and back, for Android to keep while Gallery is closed in the background.
 * It keeps little, and closes an app that gives it too much.
 */

/** The most bytes of edits given to Android to keep: several minutes of drawing without a stop. */
private const val MAX_DRAFT = 300_000

/**
 * [edits] as bytes, or null if there's so much markup that Android couldn't keep them. Then they're
 * all let go: coming back without the marks alone could show what they were covering.
 */
fun encodeEdits(edits: Edits): ByteArray? {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.writeInt(edits.quarterTurns)
        out.writeBoolean(edits.flipped)
        out.writeFloat(edits.straighten)
        for (side in edits.crop.run { listOf(left, top, right, bottom) }) out.writeFloat(side)
        out.writeUTF(edits.aspect.name)
        out.writeUTF(edits.filter.name)
        val a = edits.adjustments
        for (amount in listOf(a.brightness, a.contrast, a.saturation, a.warmth, a.highlights, a.shadows, a.vignette, a.sharpen)) {
            out.writeFloat(amount)
        }
        out.writeInt(edits.markup.size)
        for (mark in edits.markup) {
            when (mark) {
                is Mark.Stroke -> {
                    out.writeBoolean(true)
                    out.writeInt(mark.points.size)
                    mark.points.forEach(out::writeFloat)
                    out.writeInt(mark.color)
                    out.writeFloat(mark.width)
                    out.writeBoolean(mark.highlighter)
                }
                is Mark.Label -> {
                    out.writeBoolean(false)
                    out.writeFloat(mark.x)
                    out.writeFloat(mark.y)
                    val text = mark.text.toByteArray()
                    out.writeInt(text.size)
                    out.write(text)
                    out.writeInt(mark.color)
                    out.writeFloat(mark.size)
                    out.writeFloat(mark.angle)
                    out.writeBoolean(mark.mirrored)
                }
            }
        }
    }
    return bytes.toByteArray().takeIf { it.size <= MAX_DRAFT }
}

/** The edits [encodeEdits] made [bytes] of, or null if they can't be read (an update changed how they're kept). */
fun decodeEdits(bytes: ByteArray): Edits? = runCatching {
    DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        Edits(
            quarterTurns = input.readInt(),
            flipped = input.readBoolean(),
            straighten = input.readFloat(),
            crop = CropRect(input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat()),
            aspect = CropAspect.valueOf(input.readUTF()),
            filter = Filter.valueOf(input.readUTF()),
            adjustments = Adjustments(
                input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat(),
                input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat(),
            ),
            markup = List(input.readInt()) {
                if (input.readBoolean()) {
                    Mark.Stroke(List(input.readInt()) { input.readFloat() }, input.readInt(), input.readFloat(), input.readBoolean())
                } else {
                    Mark.Label(
                        input.readFloat(), input.readFloat(), String(ByteArray(input.readInt()).also(input::readFully)),
                        input.readInt(), input.readFloat(), input.readFloat(), input.readBoolean(),
                    )
                }
            },
        )
    }
}.getOrNull()
