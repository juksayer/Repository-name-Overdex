package com.example.overdex.battle.observation

import kotlin.math.abs
import kotlin.math.roundToInt

/** A native bench card has a slate upper rim, a white CP heading, and a thin HP track below it.
 * The card can move vertically inside its calibrated half of the screen. */
internal object PlayerBenchCardHpMeasurer {
    /** Exclusive bottom of the CP header in the input image's coordinates. */
    data class Reading(val filledFraction: Float, val headerBottom: Int)

    fun measure(width: Int, height: Int, pixelAt: (Int, Int) -> Int): Reading? {
        if (width < 32 || height < 38) return null
        val minBarOffset = (width * .72f).toInt()
        val maxBarOffset = (width * .94f).roundToInt()
        for (top in 0 until height - minBarOffset) {
            if (!hasUpperRim(width, top, pixelAt)) continue
            val headerBottom = top + (width * .33f).roundToInt()
            if (!hasHeaderText(width, top, headerBottom, pixelAt)) continue
            var previous: Row? = null
            var rowCount = 0
            var supported: Row? = null
            // Verify both vertical edges of the strip. A broad field of colour isn't a bar.
            for (y in top + minBarOffset..minOf(top + maxBarOffset, height - 1)) {
                val row = barAt(width, height, y, pixelAt)
                if (row != null && (previous == null || row.agrees(previous, width))) {
                    rowCount++
                    supported = row
                } else {
                    if (supported != null && rowCount in minThickness(width)..maxThickness(width) &&
                        y - rowCount > top + minBarOffset && row == null) {
                        return Reading(supported.live.toFloat() / supported.width, headerBottom)
                    }
                    rowCount = if (row == null) 0 else 1
                    supported = row
                }
                previous = row
            }
        }
        return null
    }

    private fun minThickness(width: Int) = maxOf(2, (width * .018f).roundToInt())
    private fun maxThickness(width: Int) = maxOf(4, (width * .075f).roundToInt())

    private fun hasUpperRim(width: Int, top: Int, pixelAt: (Int, Int) -> Int): Boolean {
        var samples = 0
        var rim = 0
        for (x in width / 5 until width * 4 / 5 step maxOf(1, width / 45)) {
            samples++
            val color = pixelAt(x, top)
            val b = color and 255
            val g = color ushr 8 and 255
            val r = color ushr 16 and 255
            if (b >= r + 19 && b >= g + 3 && b in 55..212) {
                if (contrast(color, pixelAt(x, top + maxOf(2, width / 25))) >= 12) rim++
            }
        }
        return rim * 3 >= samples * 2
    }

    private fun hasHeaderText(width: Int, top: Int, bottom: Int, pixelAt: (Int, Int) -> Int): Boolean {
        var letterRows = 0
        for (y in top + maxOf(1, width / 25) until bottom) {
            var previous = false
            var strokes = 0
            var white = 0
            for (x in width / 8 until width * 9 / 10) {
                val p = pixelAt(x, y)
                val r = p ushr 16 and 255
                val g = p ushr 8 and 255
                val b = p and 255
                val light = minOf(r, g, b) >= 167 && maxOf(r, g, b) - minOf(r, g, b) <= 48
                if (light) {
                    if (!previous) strokes++
                    white++
                }
                previous = light
            }
            if (strokes >= 3 && white in maxOf(4, width / 16)..width / 2) letterRows++
            if (letterRows >= maxOf(2, width / 25)) return true
        }
        return false
    }

    private data class Row(val left: Int, val width: Int, val live: Int, val color: Int) {
        fun agrees(other: Row, cropWidth: Int): Boolean {
            val tolerance = maxOf(1, cropWidth / 80)
            return color == other.color && abs(left - other.left) <= tolerance &&
                abs(width - other.width) <= tolerance && abs(live - other.live) <= tolerance
        }
    }

    private fun barAt(width: Int, height: Int, y: Int, pixelAt: (Int, Int) -> Int): Row? {
        val minWidth = (width * .67f).roundToInt()
        val maxWidth = (width * .88f).roundToInt()
        val edgeTolerance = maxOf(1, width / 80)
        var left = 1
        while (left <= width / 4) {
            val fill = tone(pixelAt(left, y))
            if (fill <= TAIL) { left++; continue }
            var x = left + 1
            while (x < width && tone(pixelAt(x, y)) == fill) x++
            val live = x - left
            // An antialiased fill/tail boundary may occupy one source column.
            var tail = x
            while (tail < width && tail - x <= edgeTolerance && tone(pixelAt(tail, y)) == OTHER) tail++
            if (tail < width && tail - x <= edgeTolerance && tone(pixelAt(tail, y)) == TAIL) {
                x = tail + 1
                while (x < width && tone(pixelAt(x, y)) == TAIL) x++
            }
            val length = x - left
            if (length in minWidth..maxWidth && x in width * 3 / 4 until width - 1 &&
                contrast(pixelAt(left - 1, y), pixelAt(left, y)) >= 30 && tone(pixelAt(x, y)) == OTHER) {
                // A disabled card itself can be slate. A real empty track must have visible
                // horizontal edges; treating its backdrop as track understates a full bar.
                if (length == live || hasTrackEdges(tail, x, y, width, height, pixelAt)) {
                    return Row(left, length, live, fill)
                }
            }
            left = x
        }
        return null
    }

    private fun hasTrackEdges(left: Int, right: Int, y: Int, width: Int, height: Int,
                              pixelAt: (Int, Int) -> Int): Boolean {
        val offset = maxOf(3, width / 20)
        if (left >= right || y < offset || y + offset >= height) return false
        var supported = 0
        for (quarter in 1..3) {
            val x = left + (right - left) * quarter / 4
            val track = pixelAt(x, y)
            if (contrast(track, pixelAt(x, y - offset)) >= 12 &&
                contrast(track, pixelAt(x, y + offset)) >= 12) supported++
        }
        return supported >= 2
    }

    private fun contrast(a: Int, b: Int) = maxOf(
        abs((a ushr 16 and 255) - (b ushr 16 and 255)),
        abs((a ushr 8 and 255) - (b ushr 8 and 255)),
        abs((a and 255) - (b and 255)))

    private const val OTHER = 0
    private const val TAIL = 1
    private fun tone(pixel: Int): Int {
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        return when {
            g >= 140 && g - r >= 40 && g - b in 10..85 && b - r >= 12 -> 2 // mint
            r >= 145 && r - g >= 45 && r - b >= 38 && abs(g - b) <= 35 -> 3 // red
            minOf(r, g) >= 150 && abs(r - g) <= 55 && minOf(r, g) - b >= 45 -> 4 // yellow
            r in 43..165 && g in 65..173 && b in 80..205 && b >= g + 6 && b >= r + 7 -> TAIL
            else -> OTHER
        }
    }
}
