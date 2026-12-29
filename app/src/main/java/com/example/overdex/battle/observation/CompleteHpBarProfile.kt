package com.example.overdex.battle.observation

import kotlin.math.max

/** Geometry/color evidence is not an HP amount. In particular orange-only is never zero. */
internal data class CompleteHpBarSample(
    val bounds: BattleCropBounds,
    val confidence: Float,
    val interiorColumns: Int,
    val liveColumns: Int,
    val damageColumns: Int,
    val orangeOnly: Boolean,
    val railBrightness: Float,
    val backgroundBrightness: Float?,
    val hpSample: TrackedTerminalHpBarSample? = null,
    val backgroundMaskedColumns: Int = 0,
    val unmaskedUncertainColumns: Int = 0,
    val possibleLiveColumns: Int = liveColumns,
    val coherentDamage: Boolean = orangeOnly,
    // Positive support only. A missing prefix says nothing about survival or the endpoint.
    val continuousLiveColumns: Int = 0,
    val liveOffset: Int = -1,
    val damageOffset: Int = -1,
) {
    // A geometry prior only. Callers may publish HP exclusively from hpSample.
    fun anchor() = ActiveHpBarMeasurement(bounds.left, bounds.top, bounds.right, bounds.bottom,
        hpSample?.measurement?.filledFraction ?: 0f, confidence)
}

internal object CompleteHpBarProfile {
    // The high byte stores the live hue family, zero for every other pixel.
    // Permit edge blending on up to a fifth of this outline's sampled height.
    private fun uniformFamily(column: IntArray): Int {
        if (column.size < 3) return 0
        val required = column.size - column.size / 5
        nextStart@ for (start in 0..column.size - required) {
            val first = column[start]
            val family = first ushr 24
            if (family == 0) continue
            var lowR = first shr 16 and 255
            var lowG = first shr 8 and 255
            var lowB = first and 255
            var highR = lowR
            var highG = lowG
            var highB = lowB
            for (i in start + 1 until start + required) {
                val pixel = column[i]
                if (pixel ushr 24 != family) continue@nextStart
                val r = pixel shr 16 and 255
                val g = pixel shr 8 and 255
                val b = pixel and 255
                lowR = minOf(lowR, r)
                lowG = minOf(lowG, g)
                lowB = minOf(lowB, b)
                highR = maxOf(highR, r)
                highG = maxOf(highG, g)
                highB = maxOf(highB, b)
                if (maxOf(highR - lowR, highG - lowG, highB - lowB) > 12) continue@nextStart
            }
            return family
        }
        return 0
    }

    fun measure(bar: ActiveHpBarMeasurement, territory: BattleCropBounds, pixelAt: (Int, Int) -> Int): CompleteHpBarSample {
        val inset = max(2, bar.width / 80)
        val vertical = max(2, (bar.bottom - bar.top) / 4)
        val left = bar.left + inset
        val right = bar.right - inset
        val top = bar.top + vertical
        val bottom = bar.bottom - vertical
        val orange = BooleanArray(right - left)
        // Reuse the color pass. Never search for a second run after a gap or orange.
        val column = IntArray((bottom - top).coerceAtLeast(0))
        var prefixOpen = true
        var prefixFamily = 0
        var liveOffset = -1
        var prefix = 0
        var live = 0
        var possibleLive = 0
        val uncertain = BooleanArray(right - left)
        val protectedColor = BooleanArray(right - left)
        for (x in left until right) {
            var livePixels = 0
            var orangePixels = 0
            var possibleLiveColor = false
            for (y in top until bottom) {
                val c = pixelAt(x, y)
                val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
                val hi = maxOf(r, g, b); val lo = minOf(r, g, b); val delta = hi - lo
                val hue = when {
                    delta == 0 -> 0f
                    hi == r -> ((g - b).toFloat() / delta * 60f + 360f) % 360f
                    hi == g -> (b - r).toFloat() / delta * 60f + 120f
                    else -> (r - g).toFloat() / delta * 60f + 240f
                }
                val saturated = hi > 0 && delta * 255 >= hi * 100
                val liveHue = hue < 16f || hue in 48f..190f || hue >= 348f
                // Allow a dimmer core of the orange range. Borderline hues
                // retain their original red/yellow protection.
                val dimOrange = hi >= 145 && hue in 19f..44f
                if (prefixOpen) column[y - top] = 0
                if (saturated && (hi >= 160 || dimOrange)) {
                    if (hue in 16f..48f) orangePixels++
                    else if (liveHue) {
                        livePixels++
                        if (prefixOpen && c ushr 24 == 255) {
                            val family = when {
                                hue < 16f || hue >= 348f -> 1
                                hue <= 85f -> 2
                                else -> 3
                            }
                            column[y - top] = (family shl 24) or (c and 0xffffff)
                        }
                    }
                    else uncertain[x - left] = true
                    // Bright effects/unknown colors are never background-mask candidates.
                    protectedColor[x - left] = true
                } else if (delta >= 25 && hi >= 80 && hue !in 16f..48f) {
                    uncertain[x - left] = true
                    // Preserve even dim red/yellow/green slivers as unresolved evidence.
                    // Darkness or location after an orange run cannot erase possible HP.
                    if (liveHue || hi >= 160) protectedColor[x - left] = true
                    if (liveHue) possibleLiveColor = true
                }
            }
            if (prefixOpen) {
                val family = if (livePixels > 0) uniformFamily(column) else 0
                when {
                    family != 0 && (prefix == 0 || family == prefixFamily) -> {
                        if (prefix == 0) liveOffset = x - left
                        prefixFamily = family
                        prefix++
                    }
                    // Up to three inset/antialiased columns can precede the fill.
                    prefix > 0 || x - left >= 3 || orangePixels > 0 -> prefixOpen = false
                }
            }
            // Even one surviving source column blocks orange-only. Never erode the mask.
            if (livePixels > 0) live++
            if (livePixels > 0 || possibleLiveColor) possibleLive++
            orange[x - left] = orangePixels >= max(2, (bottom - top) * 3 / 5)
        }
        val first = orange.indexOfFirst { it }
        val last = orange.indexOfLast { it }
        val damage = orange.count { it }
        val coherentDamage = first in 0..3 && damage >= 3 && damage >= (last - first + 1) * .9f
        var backgroundMasked = 0
        var unmaskedUncertain = 0
        for (column in uncertain.indices) {
            if (!uncertain[column]) continue
            // A derived color-test mask only, after independently verified whole-bar geometry.
            // Mask dim non-HP-colored uncertainty strictly AFTER a coherent damage prefix.
            // Keep uncertainty before/inside fill, bright effects, and all possible live HP.
            if (coherentDamage && live == 0 && column > last && !protectedColor[column]) backgroundMasked++
            else unmaskedUncertain++
        }
        val orangeOnly = live == 0 && unmaskedUncertain == 0 && coherentDamage
        fun brightness(c: Int) = maxOf(c ushr 16 and 255, c ushr 8 and 255, c and 255).toFloat()
        val rail = (left until right).sumOf { x ->
            (brightness(pixelAt(x, bar.top)) + brightness(pixelAt(x, bar.bottom))).toDouble()
        }.toFloat() / ((right - left) * 2)
        val backgroundRows = listOf(bar.top - 3, bar.bottom + 3).filter { it in territory.top until territory.bottom }
        val background = backgroundRows.takeIf { it.isNotEmpty() }?.let { rows ->
            rows.sumOf { y -> (left until right).sumOf { x -> brightness(pixelAt(x, y)).toDouble() } }.toFloat() /
                ((right - left) * rows.size)
        }
        return CompleteHpBarSample(BattleCropBounds(bar.left, bar.top, bar.right, bar.bottom),
            bar.confidence, right - left, live, damage, orangeOnly, rail, background,
            backgroundMaskedColumns = backgroundMasked, unmaskedUncertainColumns = unmaskedUncertain,
            possibleLiveColumns = possibleLive, coherentDamage = coherentDamage, continuousLiveColumns = prefix,
            liveOffset = liveOffset, damageOffset = first)
    }
}
