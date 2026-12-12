package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.model.observation.OcrBox
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A later native OCR word can corroborate the same glyphs in an earlier, independently retained frame. */
internal class ReplayBlockGlyphTemplate private constructor(
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val left: Int,
    private val top: Int,
    private val width: Int,
    private val height: Int,
    private val ink: BooleanArray,
    private val inkCount: Int,
) {
    fun matches(crop: ArchivedCropCaptured, argb: (Int, Int) -> Int): Boolean {
        if (sourceWidth != crop.sourceWidth || sourceHeight != crop.sourceHeight) return false
        val xTravel = (width * .04f).roundToInt().coerceIn(2, 16)
        val yTravel = (height * .35f).roundToInt().coerceIn(2, 16)
        val windowLeft = maxOf(crop.cropLeft, left - xTravel)
        val windowTop = maxOf(crop.cropTop, top - yTravel)
        val windowRight = minOf(crop.cropRight, left + width + xTravel)
        val windowBottom = minOf(crop.cropBottom, top + height + yTravel)
        val windowWidth = windowRight - windowLeft
        val windowHeight = windowBottom - windowTop
        if (windowWidth < width || windowHeight < height) return false
        val pixels = BooleanArray(windowWidth * windowHeight) { index ->
            isWhiteInk(argb(windowLeft - crop.cropLeft + index % windowWidth,
                windowTop - crop.cropTop + index / windowWidth))
        }
        for (y in 0..windowHeight - height) for (x in 0..windowWidth - width) {
            var candidateInk = 0
            var sharedInk = 0
            for (row in 0 until height) for (column in 0 until width) {
                if (!pixels[(y + row) * windowWidth + x + column]) continue
                candidateInk++
                if (ink[row * width + column]) sharedInk++
            }
            // Coverage rejects partial words. Normalized overlap also
            // penalizes rails, shield glints, or bloom filling the strip.
            if (sharedInk >= inkCount * .85f &&
                sharedInk * sharedInk >= .82f * .82f * inkCount * candidateInk) return true
        }
        return false
    }

    companion object {
        fun from(crop: ArchivedCropCaptured, bounds: OcrBox, argb: (Int, Int) -> Int): ReplayBlockGlyphTemplate? {
            val left = floor(bounds.left).toInt()
            val top = floor(bounds.top).toInt()
            val right = ceil(bounds.right).toInt()
            val bottom = ceil(bounds.bottom).toInt()
            val width = right - left
            val height = bottom - top
            if (left < 0 || top < 0 || right > crop.cropRight - crop.cropLeft ||
                bottom > crop.cropBottom - crop.cropTop ||
                width.toFloat() / crop.sourceWidth !in .08f .. .26f ||
                height.toFloat() / crop.sourceWidth !in .01f .. .065f) return null
            val ink = BooleanArray(width * height) { i -> isWhiteInk(argb(left + i % width, top + i / width)) }
            val inkCount = ink.count { it }
            if (inkCount.toFloat() / ink.size !in .07f .. .45f) return null
            return ReplayBlockGlyphTemplate(crop.sourceWidth, crop.sourceHeight, crop.cropLeft + left,
                crop.cropTop + top, width, height, ink, inkCount)
        }

        private fun isWhiteInk(argb: Int): Boolean {
            val red = argb shr 16 and 255
            val green = argb shr 8 and 255
            val blue = argb and 255
            val lower = minOf(red, green, blue)
            return lower >= 240 && maxOf(red, green, blue) - lower <= 28
        }
    }
}
