package com.example.overdex.battle.observation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Only an unobscured bright rim with a separate row of lettering can anchor the lower controls.
 * Dim controls, single-button layouts and text alone are deliberately left for future work.
 */
internal class BattleControlLandmarks(
    private val width: Int,
    private val height: Int,
    private val base: Int,
    private val pixels: IntArray,
) {
    data class Control(val ring: BattleCropBounds, val label: BattleCropBounds)

    fun find(left: Boolean): Control? {
        val start = if (left) width / 8 else width / 2
        val end = if (left) width / 2 else width * 7 / 8
        val step = maxOf(1, width / 240)
        var candidate: Control? = null
        for (y in base + width / 12 until height - width / 8 step step) {
            var l = start
            while (l < end && !white(l, y)) l++
            var r = end - 1
            while (r > l && !white(r, y)) r--
            if (r - l !in width * 17 / 100..width * 21 / 100) continue
            val cx = (l + r) / 2
            val radius = (r - l) / 2
            if (y - radius < base || y + radius >= height) continue
            // A horizontal chord alone is ambiguous. Verify the same circle around the dial,
            // including contrast just outside it so a solid white background cannot qualify.
            val inset = maxOf(1, width / 220)
            var support = 0
            for ((dx, dy) in directions) {
                fun brightAt(distance: Int) =
                    white(cx + (dx * distance).roundToInt(), y + (dy * distance).roundToInt())
                if (brightAt(radius - inset) && !brightAt(radius + inset)) support++
            }
            if (support < 21) continue
            val label = lettering(cx, y + radius) ?: continue
            val hit = Control(BattleCropBounds(l, y - radius, r + 1, y + radius + 1), label)
            val previous = candidate
            if (previous != null && abs(previous.ring.top - hit.ring.top) > width / 50) return null
            if (previous == null || r - l + 1 > previous.ring.right - previous.ring.left) candidate = hit
        }
        return candidate
    }

    private fun lettering(cx: Int, bottom: Int): BattleCropBounds? {
        var l = width
        var r = 0
        var t = height
        var b = 0
        var count = 0
        for (y in bottom + width / 55..minOf(height - 1, bottom + width / 14)) {
            for (x in cx - width / 6..cx + width / 6) {
                if (!white(x, y)) continue
                l = minOf(l, x)
                r = maxOf(r, x + 1)
                t = minOf(t, y)
                b = maxOf(b, y + 1)
                count++
            }
        }
        if (r - l !in width / 10..width * 31 / 100 || b - t !in width / 60..width / 25 ||
            abs((l + r) / 2 - cx) > width / 40 ||
            count !in (b - t) * (r - l) / 12..(b - t) * (r - l) / 2) return null
        return BattleCropBounds(l, t, r, b)
    }

    private fun white(x: Int, y: Int): Boolean {
        if (x !in 0 until width || y !in base until height) return false
        val p = pixels[(y - base) * width + x]
        return minOf(p shr 16 and 255, p shr 8 and 255, p and 255) >= 193
    }

    private companion object {
        val directions = List(24) { cos(it * PI / 12) to sin(it * PI / 12) }
    }
}
