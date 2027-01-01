package app.roll.gallery.data

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A move of points on a flat picture: turning, mirroring, enlarging and sliding in any mix. A point
 * (x, y) goes to (a·x + c·y + e, b·x + d·y + f).
 */
data class Placing(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    /** Where x of the point ([x], [y]) goes. */
    fun x(x: Float, y: Float): Float = a * x + c * y + e

    /** Where y of the point ([x], [y]) goes. */
    fun y(x: Float, y: Float): Float = b * x + d * y + f

    /** How much lengths grow. */
    val scale: Float get() = sqrt(abs(a * d - b * c))

    /** Whether it mirrors, so that writing would come out backwards. */
    val mirrors: Boolean get() = a * d - b * c < 0

    /** This one and then [next]. */
    fun then(next: Placing): Placing = Placing(
        next.a * a + next.c * b, next.b * a + next.d * b,
        next.a * c + next.c * d, next.b * c + next.d * d,
        next.a * e + next.c * f + next.e, next.b * e + next.d * f + next.f,
    )

    /** The one that undoes this. */
    fun undone(): Placing {
        val det = a * d - b * c
        return Placing(d / det, -b / det, -c / det, a / det, (c * f - d * e) / det, (b * e - a * f) / det)
    }
}

/**
 * Where each point of a photo ends up in the finished picture: from pixels of the photo as it was
 * before editing ([width] × [height]) to pixels of the result, [outWidth] × [outHeight]. It goes
 * through the same steps as the pixels do ([Edits]: turn, mirror, straighten, crop), so that
 * markup, which is kept by its place in the photo, stays on what it was drawn on.
 */
fun placing(edits: Edits, width: Float, height: Float, outWidth: Float, outHeight: Float): Placing {
    val turns = ((edits.quarterTurns % 4) + 4) % 4
    val turned = when (turns) {
        1 -> Placing(0f, 1f, -1f, 0f, height, 0f)
        2 -> Placing(-1f, 0f, 0f, -1f, width, height)
        3 -> Placing(0f, -1f, 1f, 0f, 0f, width)
        else -> Placing(1f, 0f, 0f, 1f, 0f, 0f)
    }
    val w = if (turns % 2 == 0) width else height
    val h = if (turns % 2 == 0) height else width
    val mirrored = if (edits.flipped) turned.then(Placing(-1f, 0f, 0f, 1f, w, 0f)) else turned
    val radians = Math.toRadians(edits.straighten.toDouble())
    val zoom = straightenScale(w, h, edits.straighten)
    val cos = cos(radians).toFloat() * zoom
    val sin = sin(radians).toFloat() * zoom
    // About the middle.
    val straightened = mirrored.then(Placing(cos, sin, -sin, cos, w / 2 - cos * w / 2 + sin * h / 2, h / 2 - sin * w / 2 - cos * h / 2))
    val c = edits.crop
    val across = outWidth / ((c.right - c.left) * w)
    val down = outHeight / ((c.bottom - c.top) * h)
    return straightened.then(Placing(across, 0f, 0f, down, -c.left * w * across, -c.top * h * down))
}

/**
 * [mark], drawn on the finished picture ([outWidth] × [outHeight]: positions as fractions of it,
 * sizes of its shorter side), as it's kept: by its place in the photo, [width] × [height] before
 * editing, which [placing] puts on that picture.
 */
fun Mark.ontoPhoto(placing: Placing, width: Float, height: Float, outWidth: Float, outHeight: Float): Mark {
    val back = placing.undone()
    // From the finished picture's shorter side to the photo's.
    val size = minOf(outWidth, outHeight) * back.scale / minOf(width, height)
    fun point(x: Float, y: Float) = listOf(
        back.x(x * outWidth, y * outHeight) / width,
        back.y(x * outWidth, y * outHeight) / height,
    )
    return when (this) {
        is Mark.Stroke -> copy(points = points.chunked(2).flatMap { (x, y) -> point(x, y) }, width = this.width * size)
        is Mark.Label -> {
            val (px, py) = point(x, y)
            copy(
                x = px, y = py, size = this.size * size,
                angle = Math.toDegrees(atan2(back.b, back.a).toDouble()).toFloat(),
                mirrored = placing.mirrors,
            )
        }
    }
}

/**
 * How to draw [label]'s writing in the finished picture: the placing to draw it with, from a
 * plain line of text at (0, 0), [textWidth] pixels long with letters [textSize] high. The photo
 * is [width] × [height] before editing. The writing stays over the same part of the photo and
 * turns with it, but is never backwards: when the photo is mirrored, it's turned round within the
 * same space.
 */
fun labelPlacing(label: Mark.Label, placing: Placing, width: Float, height: Float, textWidth: Float, textSize: Float): Placing {
    val radians = Math.toRadians(label.angle.toDouble())
    val k = label.size * minOf(width, height) / textSize
    val cos = cos(radians).toFloat() * k
    val sin = sin(radians).toFloat() * k
    val down = if (label.mirrored) -1f else 1f
    val onPhoto = Placing(cos, sin, -sin * down, cos * down, label.x * width, label.y * height)
    val drawn = onPhoto.then(placing)
    return if (drawn.mirrors) Placing(-1f, 0f, 0f, 1f, textWidth, 0f).then(drawn) else drawn
}
