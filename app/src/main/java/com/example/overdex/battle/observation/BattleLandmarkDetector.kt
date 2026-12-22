package com.example.overdex.battle.observation

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pixel observations only. In particular, a row of icons says nothing here about the count. */
internal data class BattleLandmark(
    val region: BattleRegionId,
    val bounds: BattleCropBounds?,
    val status: Status,
) {
    enum class Status { MEASURED, UNAVAILABLE, AMBIGUOUS, MASKED, UNSUPPORTED }
}

/**
 * One instance per diagnostic collector. Search areas are fractions of the whole image, never
 * taken from the profile under evaluation. Coordinates are capture pixels, right/bottom exclusive.
 * The scratch space is reused between bands and frames and never escapes the collector.
 */
internal class BattleLandmarkDetector {
    private var pixels = IntArray(0)

    fun detect(
        width: Int,
        height: Int,
        excluded: List<BattleCropBounds> = emptyList(),
        readRows: (firstRow: Int, rowCount: Int, target: IntArray) -> Unit,
    ): List<BattleLandmark> {
        if (width < 320 || height < width || height > 8192) return unsupported()
        val hpTop = height / 5
        val hpRows = height * 7 / 10 - hpTop
        if (width.toLong() * hpRows > MAX_BAND_PIXELS) return unsupported()
        if (pixels.size < width * hpRows) pixels = IntArray(width * hpRows)
        // Inferred screen lanes are geometric comparisons only. A bar in the centre does
        // not establish a charged attack, side, HP value or owner.
        val found = mutableMapOf<BattleRegionId, MutableList<BattleCropBounds>>()
        val masked = mutableSetOf<BattleRegionId>()
        fun offer(id: BattleRegionId, box: BattleCropBounds) {
            if (excluded.any { it.intersects(box) }) {
                masked.add(id)
                return
            }
            val boxes = found.getOrPut(id) { mutableListOf() }
            // A multi-pixel border can support several nearly coincident outlines.
            val tolerance = maxOf(2, width / 100)
            if (boxes.none { it.near(box, tolerance) }) boxes.add(box)
        }

        val panelRows = height / 5
        readRows(0, panelRows, pixels)
        BattlePanelLocator(width, panelRows, pixels).locate { side, panel, name, balls, shields ->
            val ids = if (side) player else opponent
            // Even a convincing retained badge must never become a native landmark.
            if (excluded.any { it.intersects(panel) }) masked.addAll(ids)
            else {
                offer(ids[0], panel)
                offer(ids[1], name)
                offer(ids[2], balls)
                offer(ids[3], shields)
            }
        }

        readRows(hpTop, hpRows, pixels)
        val bars = ActiveHpBarMeasurer.measureAll(width, hpRows, (width * .29f).roundToInt(), pixels)
        for (bar in bars) {
            val lane = when (bar.centerX / width) {
                in 0.14f..0.345f -> BattleRegionId.PLAYER_HP
                in 0.45f..0.55f -> BattleRegionId.CHARGED_IMPACT_HP
                in 0.655f..0.86f -> BattleRegionId.OPPONENT_HP
                else -> continue
            }
            offer(lane, BattleCropBounds(bar.left, hpTop + bar.top, bar.right, hpTop + bar.bottom + 1))
        }

        val base = height * 3 / 4
        readRows(base, height - base, pixels)
        val controls = BattleControlLandmarks(width, height, base, pixels)
        val left = controls.find(left = true)
        val right = controls.find(left = false)
        if (left != null && right != null &&
            abs(left.ring.top - right.ring.top) <= width / 40 &&
            abs(left.ring.bottom - right.ring.bottom) <= width / 40) {
            val pair = BattleCropBounds(left.ring.left, minOf(left.ring.top, right.ring.top),
                right.ring.right, maxOf(left.ring.bottom, right.ring.bottom))
            if (excluded.any { it.intersects(pair) }) masked.addAll(controlIds)
            else {
                offer(BattleRegionId.PLAYER_CHARGE_MOVE_CONTROLS, pair)
                offer(BattleRegionId.PLAYER_CHARGE_MOVE_NAME_LEFT, left.label)
                offer(BattleRegionId.PLAYER_CHARGE_MOVE_NAME_RIGHT, right.label)
            }
        }
        return regions.map { id ->
            val boxes = found[id].orEmpty()
            val status = when {
                boxes.size == 1 -> BattleLandmark.Status.MEASURED
                boxes.size > 1 -> BattleLandmark.Status.AMBIGUOUS
                id in masked -> BattleLandmark.Status.MASKED
                else -> BattleLandmark.Status.UNAVAILABLE
            }
            BattleLandmark(id, boxes.singleOrNull(), status)
        }
    }

    private fun BattleCropBounds.intersects(b: BattleCropBounds) =
        left < b.right && right > b.left && top < b.bottom && bottom > b.top

    private fun BattleCropBounds.near(b: BattleCropBounds, tolerance: Int) =
        abs(left - b.left) <= tolerance && abs(right - b.right) <= tolerance &&
            abs(top - b.top) <= tolerance && abs(bottom - b.bottom) <= tolerance

    companion object {
        private const val MAX_BAND_PIXELS = 1_500_000L
        private val player = listOf(BattleRegionId.PLAYER_TEAM_INFO, BattleRegionId.PLAYER_SPECIES_NAME,
            BattleRegionId.PLAYER_POKE_BALLS, BattleRegionId.PLAYER_SHIELDS)
        private val opponent = listOf(BattleRegionId.OPPONENT_TEAM_INFO, BattleRegionId.OPPONENT_SPECIES_NAME,
            BattleRegionId.OPPONENT_POKE_BALLS, BattleRegionId.OPPONENT_SHIELDS)
        private val controlIds = listOf(BattleRegionId.PLAYER_CHARGE_MOVE_CONTROLS,
            BattleRegionId.PLAYER_CHARGE_MOVE_NAME_LEFT, BattleRegionId.PLAYER_CHARGE_MOVE_NAME_RIGHT)
        private val regions = player + opponent + controlIds + listOf(BattleRegionId.PLAYER_HP,
            BattleRegionId.OPPONENT_HP, BattleRegionId.CHARGED_IMPACT_HP)
        private fun unsupported() = regions.map { BattleLandmark(it, null, BattleLandmark.Status.UNSUPPORTED) }
    }
}

/** Locate the pale separator between the two rows, then verify actual edges and all five icons.
 * Fractions within a candidate panel are search limits. The rectangles reported are pixel extents.
 */
private class BattlePanelLocator(val width: Int, val rows: Int, val pixels: IntArray) {
    fun locate(accept: (Boolean, BattleCropBounds, BattleCropBounds, BattleCropBounds, BattleCropBounds) -> Unit) {
        for (player in listOf(true, false)) {
            val start = if (player) 0 else width / 2
            val end = start + width / 2
            var y = rows / 6
            while (y < rows - width / 32) {
                val row = y * width
                var x = start
                while (x < end) {
                    while (x < end && !pale(pixels[row + x])) x++
                    val l = x
                    while (x < end && pale(pixels[row + x])) x++
                    val size = x - l
                    if (size !in width * 27 / 100..width * 46 / 100 || l == start || x == end) continue
                    val top = edge(l, x, y, -1) ?: continue
                    val bottom = edge(l, x, y, 1) ?: continue
                    val h = bottom - top
                    if (h !in size * 24 / 100..size * 35 / 100) continue
                    val panel = BattleCropBounds(l, top, x, bottom)
                    if (!sideEdge(panel, l, -1) || !sideEdge(panel, x - 1, 1)) continue
                    fun area(from: Int, to: Int, upper: Boolean): BattleCropBounds {
                        val left = if (player) l + size * from / 100 else x - size * to / 100
                        val right = if (player) l + size * to / 100 else x - size * from / 100
                        return if (upper) BattleCropBounds(left, top + h / 10, right, top + h / 2)
                        else BattleCropBounds(left, top + h * 52 / 100, right, bottom - h / 12)
                    }
                    val name = ink(area(2, 67, true), Ink.TEXT) ?: continue
                    ink(area(70, 98, true), Ink.TEXT) ?: continue // CP at the other end
                    val balls = icons(listOf(area(1, 16, false), area(16, 30, false),
                        area(30, 45, false)), Ink.BALL, size) ?: continue
                    val shields = icons(listOf(area(49, 62, false), area(62, 75, false)),
                        Ink.SHIELD, size) ?: continue
                    accept(player, panel, name, balls, shields)
                    y = bottom - 1
                    break
                }
                y++
            }
        }
    }

    // Require a supported change across the edge. Do not complete a missing edge by symmetry.
    private fun edge(l: Int, r: Int, y: Int, direction: Int): Int? {
        val size = r - l
        val inset = size / 7
        val step = maxOf(1, size / 100)
        var best = (size - 2 * inset) / 2
        var boundary: Int? = null
        for (distance in size / 10..size / 5) {
            val row = y + distance * direction
            val outside = row + direction * step
            if (outside !in 0 until rows) break
            var support = 0
            for (x in l + inset until r - inset) {
                val inside = pixels[row * width + x]
                if (pale(inside) && brighter(inside, pixels[outside * width + x])) support++
            }
            if (support >= best) {
                best = support
                boundary = if (direction < 0) row else row + 1
            }
        }
        return boundary
    }

    private fun sideEdge(panel: BattleCropBounds, x: Int, direction: Int): Boolean {
        val h = panel.bottom - panel.top
        val outside = x + direction * maxOf(2, h / 20)
        if (outside !in 0 until width) return false
        var support = 0
        for (y in panel.top + h / 5 until panel.bottom - h / 5) {
            if (brighter(pixels[y * width + x - direction], pixels[y * width + outside])) support++
        }
        return support >= h / 4
    }

    private fun icons(areas: List<BattleCropBounds>, kind: Ink, size: Int): BattleCropBounds? {
        val icons = areas.map { area ->
            val box = ink(area, kind) ?: return null
            if (box.right - box.left !in size / 25..size / 8 ||
                box.bottom - box.top !in size / 28..size / 8) return null
            if (kind == Ink.BALL) includeLowerShell(area, box) else box
        }
        return BattleCropBounds(icons.minOf { it.left }, icons.minOf { it.top },
            icons.maxOf { it.right }, icons.maxOf { it.bottom })
    }

    // Red and dark ink locate a ball, but the lower shell can be almost as pale as
    // the badge. Follow connected rows with contrast against both local margins.
    private fun includeLowerShell(area: BattleCropBounds, core: BattleCropBounds): BattleCropBounds {
        val diameter = core.right - core.left
        val margin = minOf(maxOf(1, diameter / 10), core.left - area.left, area.right - core.right)
        if (margin == 0) return core
        val minRun = maxOf(3, diameter / 6)
        var bottom = core.bottom
        while (bottom < minOf(area.bottom, core.top + diameter + 1)) {
            val row = bottom * width
            var left = 0
            var right = 0
            for (i in 0 until margin) {
                val a = pixels[row + core.left - 1 - i]
                val b = pixels[row + core.right + i]
                if (!pale(a) || !pale(b)) return core.copy(bottom = bottom)
                left += brightness(a)
                right += brightness(b)
            }
            // The native panel is translucent. Estimate its center from the two
            // margins on this row, allowing a gentle gradient across the icon.
            val background = (left + right) / (2 * margin)
            val minimumBrightness = background + 9 // three levels per RGB channel on average
            var run = 0
            for (x in core.left + diameter / 5 until core.right - diameter / 5) {
                val pixel = pixels[row + x]
                run = if (pale(pixel) && brightness(pixel) >= minimumBrightness) run + 1 else 0
                if (run >= minRun) break
            }
            if (run < minRun) break
            bottom++
        }
        return core.copy(bottom = bottom)
    }

    private enum class Ink { TEXT, BALL, SHIELD }

    private fun ink(area: BattleCropBounds, kind: Ink): BattleCropBounds? {
        var l = area.right
        var t = area.bottom
        var r = area.left
        var b = area.top
        var count = 0
        val minCount = maxOf(6, (area.bottom - area.top) * (area.right - area.left) / 70)
        for (y in area.top until area.bottom) {
            // A dark patch beyond a gap can belong to the badge's rounded corner.
            if (kind == Ink.BALL && count >= minCount && y > b) break
            for (x in area.left until area.right) {
                val pixel = pixels[y * width + x]
                val red = pixel shr 16 and 255
                val green = pixel shr 8 and 255
                val blue = pixel and 255
                val hit = when (kind) {
                    Ink.TEXT -> red < 145 && green > red + 13 && blue > red + 15
                    Ink.BALL -> red > green + 45 && red > blue + 30 || maxOf(red, green, blue) < 140
                    Ink.SHIELD -> red > green + 12 && blue > green + 16 || maxOf(red, green, blue) < 140
                }
                if (!hit) continue
                l = minOf(l, x)
                t = minOf(t, y)
                r = maxOf(r, x + 1)
                b = maxOf(b, y + 1)
                count++
            }
        }
        if (count < minCount) return null
        return BattleCropBounds(l, t, r, b)
    }

    private fun pale(pixel: Int): Boolean {
        val r = pixel shr 16 and 255
        val g = pixel shr 8 and 255
        val b = pixel and 255
        return minOf(r, g, b) >= 158 && maxOf(r, g, b) - minOf(r, g, b) < 65
    }

    private fun brighter(a: Int, b: Int) = brightness(a) - brightness(b) > 45
    private fun brightness(pixel: Int) = (pixel shr 16 and 255) + (pixel shr 8 and 255) + (pixel and 255)
}
