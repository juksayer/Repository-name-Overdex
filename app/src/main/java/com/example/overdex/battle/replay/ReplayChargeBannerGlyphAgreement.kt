package com.example.overdex.battle.replay

import android.graphics.Bitmap
import com.example.overdex.model.observation.OcrBox
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Compares the letters at the native positions in two crops of the same banner.
 * This requires separately recognized reference text and does not read new words. */
internal object ReplayChargeBannerGlyphAgreement {
    fun matches(reference: Bitmap, candidate: Bitmap, line: OcrBox, move: OcrBox): Boolean {
        val width = reference.width
        val height = reference.height
        if (candidate.width != width || candidate.height != height || width !in 20..2048 || height !in 20..256)
            return false
        fun pixels(bitmap: Bitmap) = IntArray(width * height).also {
            bitmap.getPixels(it, 0, width, 0, 0, width, height)
        }
        return matches(width, height, pixels(reference), pixels(candidate), line, move)
    }

    internal fun matches(
        width: Int, height: Int, reference: IntArray, candidate: IntArray, line: OcrBox, move: OcrBox,
    ): Boolean {
        if (width !in 20..2048 || height !in 20..256 || reference.size != width * height || candidate.size != reference.size)
            return false
        fun valid(box: OcrBox) = box.left >= STEP && box.top >= STEP && box.right <= width - STEP &&
            box.bottom <= height - STEP && box.right - box.left >= 12 && box.bottom - box.top >= 12
        if (!valid(line) || !valid(move) || move.left < line.left || move.right > line.right ||
            move.top < line.top || move.bottom > line.bottom) return false

        val observed = candidate.neutralChannel()
        val original = reference.neutralChannel()
        fun agree(left: Int, right: Int, top: Int, bottom: Int, similarity: Double): Boolean? {
            var leftEnergy = 0.0
            var rightEnergy = 0.0
            var agreement = 0.0
            for (y in top until bottom) for (x in left until right) {
                val offset = y * width + x
                val a = original.stroke(offset, width).toDouble()
                val b = observed.stroke(offset, width).toDouble()
                leftEnergy += a * a
                rightEnergy += b * b
                agreement += a * b
            }
            val minimumEnergy = (right - left) * (bottom - top) * 16.0 * 16.0
            if (leftEnergy < minimumEnergy) return null
            return rightEnergy >= minimumEnergy && agreement >= similarity * sqrt(leftEnergy * rightEnergy)
        }
        if (agree(floor(line.left).toInt(), ceil(line.right).toInt(), floor(line.top).toInt(),
                ceil(line.bottom).toInt(), .90) != true) return false
        val left = floor(move.left).toInt()
        val right = ceil(move.right).toInt()
        val top = floor(move.top).toInt()
        val bottom = ceil(move.bottom).toInt()
        if (agree(left, right, top, bottom, .85) != true) return false
        // Check the suffix locally. A coincident long prefix can otherwise hide a different last letter.
        val bands = ((right - left) / 9).coerceIn(2, 40)
        val checked = (0 until bands).map { band ->
            agree(left + (right - left) * band / bands, left + (right - left) * (band + 1) / bands,
                top, bottom, .83)
        }
        return checked.count { it == true } >= (bands + 1) / 2 && checked.last() == true && false !in checked
    }

    /** The warning fades in over a changing scene. Select strong letter edges from
     * the clean reference only, and require both words to agree at fixed positions. */
    internal fun matchesWarning(
        width: Int, height: Int, reference: IntArray, candidate: IntArray, words: List<OcrBox>,
    ): Boolean = words.size == 2 && compareWords(width, height, reference, candidate, words, 16.0, .80)

    /** A second use can supply the template for a faint first banner. Require stronger agreement
     * on every word, including the actor and suffix. A featureless crop is useful only as a
     * lower bound at the final QTE grade. A failed match by itself never establishes that. */
    fun playerBanner(
        width: Int, height: Int, reference: IntArray, candidate: IntArray, words: List<OcrBox>, checkEmpty: Boolean,
    ): Boolean = words.size >= 3 && compareWords(width, height, reference, candidate, words, 9.0, .90, checkEmpty)

    private fun compareWords(
        width: Int, height: Int, reference: IntArray, candidate: IntArray, words: List<OcrBox>,
        contrast: Double, similarity: Double, checkEmpty: Boolean = false,
    ): Boolean {
        if (width !in 20..2048 || height !in 20..256 || reference.size != width * height ||
            candidate.size != reference.size || words.zipWithNext().any { (a, b) -> a.right > b.left } ||
            words.any { !(it.left >= STEP && it.top >= STEP && it.right <= width - STEP &&
                it.bottom <= height - STEP && it.width >= 12 && it.height >= 12) }) return false
        val original = reference.neutralChannel()
        val observed = candidate.neutralChannel()
        return words.all { box ->
            val xs = floor(box.left).toInt() until ceil(box.right).toInt()
            val ys = floor(box.top).toInt() until ceil(box.bottom).toInt()
            val area = xs.count() * ys.count()
            var originalEnergy = 0.0
            var observedEnergy = 0.0
            for (y in ys) for (x in xs) {
                val i = y * width + x
                val a = original.stroke(i, width).toDouble()
                val b = observed.stroke(i, width).toDouble()
                originalEnergy += a * a
                observedEnergy += b * b
            }
            if (originalEnergy < area * 16.0 * 16.0) return@all false
            if (checkEmpty) {
                if (observedEnergy > area * 6.0 * 6.0 || ys.any { y -> xs.any { x ->
                        val i = y * width + x
                        candidate[i] ushr 24 != 255 || observed[i] !in 8..247
                    } }) return@all false
            } else if (observedEnergy < area * contrast * contrast) return@all false
            val meanSquare = originalEnergy / area
            var strokes = 0
            var left = 0.0
            var right = 0.0
            var dot = 0.0
            for (y in ys) for (x in xs) {
                val i = y * width + x
                val a = original.stroke(i, width).toDouble()
                if (a * a <= meanSquare) continue
                val b = observed.stroke(i, width).toDouble()
                strokes++
                left += a * a
                right += b * b
                dot += a * b
            }
            strokes >= 12 && if (checkEmpty) dot <= .25 * sqrt(left * right)
                else right > 0.0 && dot >= similarity * sqrt(left * right)
        }
    }

    private fun IntArray.neutralChannel() = IntArray(size) { i ->
        val rgb = this[i]
        minOf(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255)
    }

    private fun IntArray.stroke(i: Int, width: Int): Int {
        val vertical = STEP * width
        return 4 * this[i] - this[i - STEP] - this[i + STEP] - this[i - vertical] - this[i + vertical]
    }

    private const val STEP = 3
}
