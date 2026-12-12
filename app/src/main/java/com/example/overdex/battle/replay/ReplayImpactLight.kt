package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Describes the pixels in one impact crop. A compact highlight can accompany a living recall too. */
@Serializable
data class ReplayImpactLight(val cropId: String, val hasCore: Boolean) {
    companion object {
        fun measure(id: String, width: Int, height: Int, pixel: (Int, Int) -> Int): ReplayImpactLight? {
            if (width < 24 || height < 24) return null
            var count = 0
            var left = width
            var right = -1
            var top = height
            var bottom = -1
            for (y in 0 until height) for (x in 0 until width) {
                val c = pixel(x, y)
                if (c ushr 24 != 255) return null
                if (minOf(c and 255, c ushr 8 and 255, c ushr 16 and 255) < 246) continue
                count++
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
            if (count == 0) return ReplayImpactLight(id, false)
            val w = right - left + 1
            val h = bottom - top + 1
            if (left <= 0 || top <= 0 || right >= width - 1 || bottom >= height - 1 ||
                w !in width / 25..width / 5 || h !in w * 2 / 3..w * 3 / 2 ||
                count.toDouble() / (w * h) !in 0.18..0.62) return null
            val cx = (left + right) / 2
            val cy = (top + bottom) / 2
            for (y in cy - 1..cy + 1) for (x in cx - 1..cx + 1) {
                val c = pixel(x, y)
                if (minOf(c and 255, c ushr 8 and 255, c ushr 16 and 255) < 246) return null
            }
            return ReplayImpactLight(id, true)
        }
    }
}
