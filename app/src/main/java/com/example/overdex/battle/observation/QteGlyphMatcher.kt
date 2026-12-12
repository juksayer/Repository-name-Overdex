package com.example.overdex.battle.observation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Finds a white type glyph on a complete colored bubble. Coordinates are local to the input crop. */
internal class QteGlyphMatcher(references: List<TypeIconReference>, tiltedWaterKey: Int, rockKey: Int) {
    private class Template(
        val key: Int, val shape: BooleanArray, val width: Int, val height: Int,
        val offsetX: Double, val offsetY: Double, val radius: Double, val color: TypeIconRgb,
    )

    private val templates = references.flatMap { reference ->
        // Surf's falling drops tilt clockwise relative to the stationary badge.
        when (reference.key) {
            tiltedWaterKey -> listOf(reference, rotate(reference, 30.0), rotate(reference, 45.0), rotate(reference, 60.0))
            rockKey -> listOf(reference, rotate(reference, -25.0), rotate(reference, -12.0),
                rotate(reference, 12.0), rotate(reference, 25.0))
            else -> listOf(reference)
        }
    }.mapNotNull { reference ->
        val pixels = reference.pixels
        val circle = reference.circle
        val glyph = whiteComponents(pixels, pixels.width, pixels.height, pixels.argb.indices.filter { index ->
            val dx = index % pixels.width - circle.centerX
            val dy = index / pixels.width - circle.centerY
            dx * dx + dy * dy < circle.radius * circle.radius * .54
        }).maxByOrNull { it.count } ?: return@mapNotNull null
        val color = TypeIconPixelMatcher.representativeColor(pixels, circle) ?: return@mapNotNull null
        Template(reference.key, mask(pixels, glyph), glyph.width, glyph.height,
            circle.centerX - glyph.midX, circle.centerY - glyph.midY, circle.radius, color)
    }

    data class Reading(val key: Int, val circle: TypeIconCircle, val score: Float)

    fun read(source: TypeIconPixelSource, minimumGlyphWidth: Int, maximumGlyphWidth: Int): Reading? {
        val bestByType = mutableMapOf<Int, Reading>()
        val glyphs = whiteComponents(source, maximumGlyphWidth, maximumGlyphWidth)
        for (glyph in glyphs) {
            if (min(glyph.width, glyph.height) < minimumGlyphWidth || glyph.count < 9) continue
            val observedShape = mask(source, glyph)
            for (template in templates) {
                val scaleX = glyph.width.toDouble() / template.width
                val scaleY = glyph.height.toDouble() / template.height
                if (scaleX / scaleY !in .76..1.31) continue
                val scale = (scaleX + scaleY) / 2
                val circle = TypeIconCircle(glyph.midX + template.offsetX * scale,
                    glyph.midY + template.offsetY * scale, template.radius * scale)
                val shape = similarity(observedShape, template.shape)
                if (shape < .63) continue
                val disk = diskSupport(source, circle, template.color)
                if (disk == null) continue
                val reading = Reading(template.key, disk.first, (.74 * shape + .26 * disk.second).toFloat())
                if (reading.score > (bestByType[reading.key]?.score ?: 0f)) bestByType[reading.key] = reading
            }
        }
        val ranked = bestByType.values.sortedByDescending { it.score }
        val best = ranked.firstOrNull() ?: return null
        return best.takeIf { it.score >= .71f && it.score - (ranked.getOrNull(1)?.score ?: 0f) >= .045f }
    }

    private fun rotate(reference: TypeIconReference, degrees: Double): TypeIconReference {
        val source = reference.pixels
        val center = reference.circle
        val radians = degrees * Math.PI / 180
        val sine = sin(radians)
        val cosine = cos(radians)
        val rotated = IntArray(source.argb.size) { index ->
            val x = index % source.width - center.centerX
            val y = index / source.width - center.centerY
            source.sample(x * cosine + y * sine + center.centerX, -x * sine + y * cosine + center.centerY)
        }
        return reference.copy(pixels = TypeIconPixels(source.width, source.height, rotated))
    }

    private fun diskSupport(pixels: TypeIconPixelSource, circle: TypeIconCircle, color: TypeIconRgb): Pair<TypeIconCircle, Double>? {
        val (x, y, r) = circle
        var bestRadius = r
        var best = 0.0
        for (scale in RADIUS_SCALES) {
            var interior = 0
            var outline = 0
            val radius = r * scale
            if (x - radius < 0 || y - radius < 0 ||
                x + radius >= pixels.width || y + radius >= pixels.height) continue
            val colors = IntArray(angles.size)
            for (i in angles.indices) {
                val dx = directionsX[i] * radius
                val dy = directionsY[i] * radius
                fun sample(fraction: Double) = pixels.pixel(
                    (x + fraction * dx).roundToInt().coerceIn(0, pixels.width - 1),
                    (y + fraction * dy).roundToInt().coerceIn(0, pixels.height - 1),
                )
                val inside = sample(.73)
                if (!colorMatches(inside, color) || distance(inside, sample(.82)) > 48 ||
                    distance(inside, sample(.62)) > 52) continue
                colors[interior++] = inside
                val outside = sample(1.12)
                val rim = maxOf(brightestRise(sample(.94), inside), brightestRise(sample(.98), inside),
                    brightestRise(sample(1.02), inside))
                if (rim >= 31 && (distance(inside, outside) >= 28 || rim >= 48)) outline++
            }
            if (outline < 8 || interior < 15) continue
            // A genuine bubble has a coherent fill. Scattered bright particles and
            // highlights on a sprite rarely enclose a glyph in one color.
            val consistent = (0 until interior).maxOf { i ->
                (0 until interior).count { other -> distance(colors[i], colors[other]) <= 56 }
            }
            val score = (consistent + outline) / (2.0 * angles.size)
            if (consistent >= 15 && score > best) {
                best = score
                bestRadius = radius
            }
        }
        return if (best >= .54) circle.copy(radius = bestRadius) to best else null
    }

    private fun brightestRise(rim: Int, inside: Int): Int =
        channel(rim, 16) + channel(rim, 8) + channel(rim, 0) -
            channel(inside, 16) - channel(inside, 8) - channel(inside, 0)

    private fun colorMatches(pixel: Int, target: TypeIconRgb): Boolean {
        if (white(pixel)) return false
        return abs(channel(pixel, 16) - target.red) + abs(channel(pixel, 8) - target.green) +
            abs(channel(pixel, 0) - target.blue) <= 110
    }

    private fun distance(a: Int, b: Int): Int = abs(channel(a, 16) - channel(b, 16)) +
        abs(channel(a, 8) - channel(b, 8)) + abs(channel(a, 0) - channel(b, 0))

    private class Component(val left: Int, val top: Int, val right: Int, val bottom: Int, val count: Int) {
        val width get() = right - left + 1
        val height get() = bottom - top + 1
        val midX get() = (left + right) / 2.0
        val midY get() = (top + bottom) / 2.0
    }

    private fun whiteComponents(
        pixels: TypeIconPixelSource, maxWidth: Int, maxHeight: Int, allowed: Iterable<Int>? = null,
    ): List<Component> {
        val width = pixels.width
        val height = pixels.height
        val remaining = BooleanArray(width * height)
        if (allowed == null) {
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) remaining[row + x] = white(pixels.pixel(x, y))
            }
        } else {
            for (i in allowed) remaining[i] = white(pixels.pixel(i % width, i / width))
        }
        val queue = IntArray(remaining.size)
        val results = mutableListOf<Component>()
        for (seed in remaining.indices) {
            if (!remaining[seed]) continue
            var read = 0
            var write = 1
            queue[0] = seed
            remaining[seed] = false
            var left = seed % width
            var right = left
            var top = seed / width
            var bottom = top
            while (read < write) {
                val index = queue[read++]
                val x = index % width
                val y = index / width
                left = min(left, x); right = max(right, x)
                top = min(top, y); bottom = max(bottom, y)
                for (dy in -1..1) for (dx in -1..1) {
                    if (x + dx !in 0 until width || y + dy !in 0 until height) continue
                    val next = index + dy * width + dx
                    if (remaining[next]) {
                        remaining[next] = false
                        queue[write++] = next
                    }
                }
            }
            if (left > 0 && right < width - 1 && top > 0 && bottom < height - 1 &&
                right - left < maxWidth && bottom - top < maxHeight && write >= 9) {
                results += Component(left, top, right, bottom, write)
            }
        }
        return results
    }

    private fun mask(pixels: TypeIconPixelSource, glyph: Component): BooleanArray =
        BooleanArray(MASK_SIZE * MASK_SIZE) { i ->
            val x = glyph.left + ((i % MASK_SIZE + .5) * glyph.width / MASK_SIZE).toInt()
            val y = glyph.top + ((i / MASK_SIZE + .5) * glyph.height / MASK_SIZE).toInt()
            white(pixels.pixel(x, y))
        }

    private fun similarity(a: BooleanArray, b: BooleanArray): Double {
        // Allow one grid cell of alignment uncertainty when a boundary pixel is antialiased.
        var best = 0.0
        for (dy in -1..1) for (dx in -1..1) {
            var intersection = 0
            var union = 0
            for (i in a.indices) {
                val x = i % MASK_SIZE + dx
                val y = i / MASK_SIZE + dy
                val expected = x in 0 until MASK_SIZE && y in 0 until MASK_SIZE && b[y * MASK_SIZE + x]
                if (a[i] && expected) intersection++
                if (a[i] || expected) union++
            }
            if (union > 0) best = max(best, intersection.toDouble() / union)
        }
        return best
    }

    private companion object {
        const val MASK_SIZE = 20
        val RADIUS_SCALES = doubleArrayOf(.77, .84, .91, .98, 1.05, 1.12, 1.19, 1.26)
        val angles = DoubleArray(24) { it * Math.PI / 12 }
        val directionsX = DoubleArray(angles.size) { cos(angles[it]) }
        val directionsY = DoubleArray(angles.size) { sin(angles[it]) }

        fun channel(pixel: Int, shift: Int) = (pixel ushr shift) and 255

        fun white(pixel: Int): Boolean {
            val r = channel(pixel, 16); val g = channel(pixel, 8); val b = channel(pixel, 0)
            val minimum = min(r, min(g, b))
            return minimum >= 200 && max(r, max(g, b)) - minimum <= 48
        }
    }
}
