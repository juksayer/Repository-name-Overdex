package com.example.overdex.battle.observation

/** A positive-only wake-up from the four native "No Protect Shields remaining!" word shapes. */
internal object ReceivingShieldPromptAttention {
    private val words = listOf(255..298, 317..431, 447..559, 579..742)
    private val clearBands = listOf(243..251, 303..309, 436..442, 565..571, 749..756)

    fun bounds(width: Int, height: Int) = BattleCropBounds(
        width * 243 / 1000, height * 467 / 1000, width * 756 / 1000, height * 486 / 1000)

    fun matches(width: Int, height: Int, pixelAt: (Int, Int) -> Int): Boolean {
        if (width < 384 || height < width * 17 / 10) return false
        val area = bounds(width, height)
        val step = maxOf(1, width / 500)
        fun inkIn(band: IntRange, word: Boolean): Boolean {
            var columns = 0
            var strokes = 0
            var dense = 0
            var ink = 0
            for (x in width * band.first / 1000 until width * band.last / 1000 step step) {
                var columnInk = 0
                for (y in area.top until area.bottom step step) {
                    if (lightGlyph(pixelAt(x, y))) columnInk++
                }
                columns++
                if (columnInk >= 2) strokes++
                if (columnInk >= 10) dense++
                ink += columnInk
            }
            return if (word) {
                strokes * 100 in 18 * columns..98 * columns &&
                    ink * 10 in 9 * columns..80 * columns && dense * 4 <= columns
            } else strokes * 4 <= columns && ink <= columns
        }
        // Word gaps also reject a bright background, wide band or solid divider.
        return clearBands.all { inkIn(it, false) } && words.all { inkIn(it, true) }
    }

    private fun lightGlyph(color: Int): Boolean {
        val r = color ushr 16 and 255
        val g = color ushr 8 and 255
        val b = color and 255
        val low = minOf(r, g, b)
        return low >= 174 && maxOf(r, g, b) - low <= 46
    }
}
