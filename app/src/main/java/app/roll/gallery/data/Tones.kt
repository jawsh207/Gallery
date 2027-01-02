package app.roll.gallery.data

import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The editor's changes that work pixel by pixel rather than through a colour matrix: lifting or
 * lowering [Adjustments.highlights] and [Adjustments.shadows] (each weighted towards the light
 * or dark parts, so the other end is left alone), then [Adjustments.sharpen] (each pixel pushed
 * away from the average of its four neighbours). Returns [bitmap] itself when none are set.
 * [isActive] lets a preview give up early when the sliders have moved on.
 */
fun applyTones(bitmap: Bitmap, a: Adjustments, isActive: () -> Boolean = { true }): Bitmap {
    if (a.highlights == 0f && a.shadows == 0f && a.sharpen == 0f) return bitmap
    val w = bitmap.width
    val h = bitmap.height
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    // getPixels turns colours into sRGB, cutting off those it can't hold. A strip said to be sRGB
    // already gives its numbers as they are, and the result is then put back in the real space.
    val wide = bitmap.wideSpace()
    val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
    val finished = toneRows(
        w, h, a,
        read = { y, rows, into ->
            if (wide == null) {
                bitmap.getPixels(into, 0, w, 0, y, w, rows)
            } else {
                val part = Bitmap.createBitmap(bitmap, 0, y, w, rows)
                // The whole of a small picture comes back as the picture itself, which others use.
                val strip = if (part === bitmap) bitmap.copy(Bitmap.Config.ARGB_8888, true) else part
                strip.setColorSpace(srgb)
                strip.getPixels(into, 0, w, 0, 0, w, rows)
                strip.recycle()
            }
        },
        write = { y, rows, from, offset -> out.setPixels(from, offset, w, 0, y, w, rows) },
        isActive = isActive,
    )
    if (!finished) {
        out.recycle()
        return bitmap
    }
    if (wide != null) out.setColorSpace(wide)
    return out
}

/** How many rows [toneRows] works on at once. */
private const val STRIP_ROWS = 256

/**
 * Works through a [w] × [h] picture a strip of [strip] rows at a time for [applyTones], because
 * every pixel of a big photo at once doesn't fit in the memory Android gives an app. [read] fills
 * an array with some rows from a given one down; [write] takes finished rows, starting at an
 * offset in an array. Each strip is read with a row to spare on either side, since sharpening
 * looks at the neighbours. Returns false if [isActive] said to stop.
 */
internal fun toneRows(
    w: Int,
    h: Int,
    a: Adjustments,
    read: (y: Int, rows: Int, into: IntArray) -> Unit,
    write: (y: Int, rows: Int, from: IntArray, offset: Int) -> Unit,
    strip: Int = STRIP_ROWS,
    isActive: () -> Boolean = { true },
): Boolean {
    val pixels = IntArray(w * minOf(h, strip + 2))
    val sharp = if (a.sharpen > 0f) IntArray(pixels.size) else pixels
    var y = 0
    while (y < h) {
        val rows = minOf(strip, h - y)
        val top = maxOf(0, y - 1)
        val held = minOf(h, y + rows + 1) - top
        read(top, held, pixels)
        if (a.highlights != 0f || a.shadows != 0f) {
            for (i in 0 until held * w) {
                if (i % w == 0 && !isActive()) return false
                val p = pixels[i]
                pixels[i] = (p and 0xFF000000.toInt()) or tone(p, a.highlights, a.shadows)
            }
        }
        if (a.sharpen > 0f) {
            for (row in y until y + rows) {
                if (!isActive()) return false
                sharpenRow(pixels, sharp, w, row - top, edge = row == 0 || row == h - 1, amount = a.sharpen * 1.5f)
            }
        }
        write(y, rows, sharp, (y - top) * w)
        y += rows
    }
    return true
}

/** One pixel's red, green and blue after [highlights] and [shadows] (see [applyTones]). */
internal fun tone(pixel: Int, highlights: Float, shadows: Float): Int {
    val r = (pixel shr 16) and 0xFF
    val g = (pixel shr 8) and 0xFF
    val b = pixel and 0xFF
    val light = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    val forShadows = shadows * (1 - light) * (1 - light) * TONE_STRENGTH
    val forHighlights = highlights * light * light * TONE_STRENGTH
    fun shift(c: Int): Int {
        var v = c.toFloat()
        v += if (forShadows > 0) forShadows * (255 - v) else forShadows * v
        v += if (forHighlights > 0) forHighlights * (255 - v) else forHighlights * v
        return v.roundToInt().coerceIn(0, 255)
    }
    return (shift(r) shl 16) or (shift(g) shl 8) or shift(b)
}

/** How far highlights and shadows can move a pixel towards white or black. */
private const val TONE_STRENGTH = 0.6f

/**
 * Sharpens row [row] of [source] ([w] pixels wide) into [target] by [amount], leaving the
 * picture's outermost pixels as they are ([edge] for its first and last rows).
 */
private fun sharpenRow(source: IntArray, target: IntArray, w: Int, row: Int, edge: Boolean, amount: Float) {
    val start = row * w
    source.copyInto(target, start, start, start + w)
    if (edge) return
    for (i in start + 1 until start + w - 1) {
        val p = source[i]
        fun channel(shift: Int): Int {
            val c = (p shr shift) and 0xFF
            val around = (((source[i - 1] shr shift) and 0xFF) + ((source[i + 1] shr shift) and 0xFF) +
                ((source[i - w] shr shift) and 0xFF) + ((source[i + w] shr shift) and 0xFF)) / 4f
            return (c + amount * (c - around)).roundToInt().coerceIn(0, 255) shl shift
        }
        target[i] = (p and 0xFF000000.toInt()) or channel(16) or channel(8) or channel(0)
    }
}

/** Darkens [bitmap]'s corners by [amount] (0 to 1), drawing onto it. */
fun drawVignette(canvas: Canvas, width: Int, height: Int, amount: Float) {
    if (amount <= 0f) return
    val radius = hypot(width.toFloat(), height.toFloat()) / 2
    val paint = Paint().apply {
        shader = RadialGradient(
            width / 2f, height / 2f, radius,
            intArrayOf(0, 0, android.graphics.Color.argb((amount * 220).roundToInt(), 0, 0, 0)),
            floatArrayOf(0f, VIGNETTE_START, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}

/** How far from the middle (as a share of the way to the corner) the vignette starts. */
const val VIGNETTE_START = 0.45f

/**
 * Draws [marks] on [canvas], [width] × [height] pixels holding the finished picture of a photo
 * that was [photoWidth] × [photoHeight] before [edits] (any units: only the shape matters). Marks
 * are kept by their place in that photo, so they're put where the edits put it (see [placing]).
 */
fun drawMarkup(canvas: Canvas, edits: Edits, photoWidth: Float, photoHeight: Float, width: Float, height: Float, marks: List<Mark> = edits.markup) {
    if (marks.isEmpty()) return
    val placing = placing(edits, photoWidth, photoHeight, width, height)
    val short = minOf(photoWidth, photoHeight)
    for (mark in marks) {
        when (mark) {
            is Mark.Stroke -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = mark.color
                    if (mark.highlighter) alpha = HIGHLIGHTER_ALPHA
                    style = Paint.Style.STROKE
                    strokeWidth = mark.width * short * placing.scale
                    strokeCap = if (mark.highlighter) Paint.Cap.SQUARE else Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val path = android.graphics.Path()
                mark.points.chunked(2).forEachIndexed { i, (px, py) ->
                    val x = placing.x(px * photoWidth, py * photoHeight)
                    val y = placing.y(px * photoWidth, py * photoHeight)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    // A dot has to have some length to be drawn.
                    if (mark.points.size == 2) path.lineTo(x + 0.1f, y)
                }
                canvas.drawPath(path, paint)
            }
            is Mark.Label -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = mark.color
                    textSize = mark.size * short * placing.scale
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setShadowLayer(textSize / 12, 0f, 0f, android.graphics.Color.argb(160, 0, 0, 0))
                }
                val at = labelPlacing(mark, placing, photoWidth, photoHeight, paint.measureText(mark.text), paint.textSize)
                canvas.save()
                canvas.concat(Matrix().apply { setValues(floatArrayOf(at.a, at.c, at.e, at.b, at.d, at.f, 0f, 0f, 1f)) })
                canvas.drawText(mark.text, 0f, -paint.ascent(), paint)
                canvas.restore()
            }
        }
    }
}

/** How see-through the highlighter is, 0 to 255. */
const val HIGHLIGHTER_ALPHA = 110

/**
 * What one-tap Enhance sets, from a photo's brightness [histogram] (256 counts, dark to light)
 * and its average colourfulness [meanSaturation] (0 to 1): spread the tones to fill the range
 * (more contrast for flat photos), lift a dark photo or calm a bright one, open up shadows and
 * hold back highlights a little, and add colour to dull photos. Gentle, so it rarely overdoes
 * a photo that was fine.
 */
fun autoEnhance(histogram: IntArray, meanSaturation: Float): Adjustments {
    val total = histogram.sum().coerceAtLeast(1)
    fun percentile(p: Float): Int {
        var seen = 0
        for (i in histogram.indices) {
            seen += histogram[i]
            if (seen >= total * p) return i
        }
        return 255
    }
    val low = percentile(0.02f)
    val high = percentile(0.98f)
    val mean = histogram.indices.sumOf { it.toLong() * histogram[it] }.toFloat() / total / 255f
    val spread = (high - low) / 255f
    return Adjustments(
        brightness = ((0.5f - mean) * 0.5f).coerceIn(-0.2f, 0.25f),
        contrast = ((0.85f - spread) * 0.6f).coerceIn(0f, 0.3f),
        saturation = ((0.35f - meanSaturation) * 0.8f).coerceIn(0f, 0.25f),
        shadows = if (low > 30 || mean < 0.4f) 0.25f else 0.15f,
        highlights = if (high > 245) -0.2f else -0.05f,
    )
}

/** [bitmap]'s brightness histogram and average colourfulness, for [autoEnhance]. */
fun measure(bitmap: Bitmap): Pair<IntArray, Float> {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val histogram = IntArray(256)
    var saturation = 0.0
    for (p in pixels) {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        histogram[((0.299f * r + 0.587f * g + 0.114f * b)).roundToInt().coerceIn(0, 255)]++
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        if (max > 0) saturation += (max - min).toDouble() / max
    }
    return histogram to (saturation / pixels.size.coerceAtLeast(1)).toFloat()
}
