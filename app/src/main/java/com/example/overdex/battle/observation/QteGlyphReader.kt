package com.example.overdex.battle.observation

import com.example.overdex.data.QteGlyphCrop
import com.example.overdex.model.AnchorRegion
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Frame-space bounds use an exclusive right and bottom, just like the old masked row fill. */
internal data class QtePixelBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** A crop reads the shared frame in place. An excluded HUD pixel appears black to every matcher stage. */
internal class QtePixelRegion(
    private val frame: TypeIconPixels,
    private val left: Int,
    private val top: Int,
    override val width: Int,
    override val height: Int,
    private val exclusions: List<QtePixelBounds>,
) : TypeIconPixelSource {
    override fun pixel(x: Int, y: Int): Int {
        val frameX = left + x
        val frameY = top + y
        for (i in exclusions.indices) {
            val block = exclusions[i]
            if (frameX >= block.left && frameX < block.right && frameY >= block.top && frameY < block.bottom) return 0
        }
        return frame.pixel(frameX, frameY)
    }
}

/** Runs the same four calibrated regions for the live reader and recorded-frame verification. */
internal class QteGlyphReader(references: List<TypeIconReference>, waterKey: Int, rockKey: Int) {
    private val matcher = QteGlyphMatcher(references, waterKey, rockKey)

    data class Finding(val crop: QteGlyphCrop, val glyph: QteGlyphMatcher.Reading, val bubbleRegion: AnchorRegion)

    fun read(pixels: TypeIconPixels, regions: Map<QteGlyphCrop, AnchorRegion>,
        exclusions: List<AnchorRegion> = emptyList(),
    ): Finding? {
        val width = pixels.width
        val height = pixels.height
        val blocks = exclusions.map {
            QtePixelBounds(floor(it.x * width).toInt(), floor(it.y * height).toInt(),
                ceil((it.x + it.width) * width).toInt(), ceil((it.y + it.height) * height).toInt())
        }
        val matches = regions.mapNotNull { (crop, region) ->
            val left = (region.x * width).roundToInt().coerceIn(0, width)
            val top = (region.y * height).roundToInt().coerceIn(0, height)
            val right = ((region.x + region.width) * width).roundToInt().coerceIn(left, width)
            val bottom = ((region.y + region.height) * height).roundToInt().coerceIn(top, height)
            val w = right - left
            val h = bottom - top
            if (w < 8 || h < 8) return@mapNotNull null
            val view = QtePixelRegion(pixels, left, top, w, h, blocks.filter {
                it.left < right && it.right > left && it.top < bottom && it.bottom > top
            })
            val glyph = matcher.read(view, (width * .023).roundToInt().coerceAtLeast(7),
                (width * .23).roundToInt()) ?: return@mapNotNull null
            val (cx, cy, radius) = glyph.circle
            if (radius * 2 < width * .135) return@mapNotNull null
            val x = (left + cx - radius).toFloat() / width
            val y = (top + cy - radius).toFloat() / height
            val bubble = AnchorRegion(x, y, (radius * 2).toFloat() / width, (radius * 2).toFloat() / height)
            if (exclusions.any { block -> x < block.x + block.width && x + bubble.width > block.x &&
                    y < block.y + block.height && y + bubble.height > block.y }) return@mapNotNull null
            Finding(crop, glyph, bubble)
        }
        val best = matches.maxByOrNull { it.glyph.score } ?: return null
        return best.takeUnless { matches.any { it.glyph.key != best.glyph.key && best.glyph.score - it.glyph.score < .055f } }
    }

    companion object {
        const val FRAME_WIDTH = 402
    }
}
