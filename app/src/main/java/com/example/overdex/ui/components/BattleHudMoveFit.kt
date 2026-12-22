package com.example.overdex.ui.components

import com.example.overdex.battle.observation.OverlayMovePossibility

internal data class HudMoveRow(val move: OverlayMovePossibility, val isFast: Boolean)
internal data class HudMovePlacement(val index: Int, val column: Int, val top: Int)

/** Presentation only. Keep the full candidate pool and its evidence upstream. */
internal fun fitHudMoves(
    rows: List<HudMoveRow>,
    heights: List<Int>,
    available: Int,
    twoColumns: Boolean,
): List<HudMovePlacement> {
    require(heights.size == rows.size)
    if (rows.isEmpty() || available <= 0) return emptyList()
    val columns = if (twoColumns) 2 else 1
    val split = (rows.size + columns - 1) / columns
    val used = IntArray(columns)
    val placed = ArrayList<HudMovePlacement>(rows.size)
    fun place(index: Int, column: Int): Boolean {
        val height = heights[index]
        if (height > available - used[column]) return false
        placed.add(HudMovePlacement(index, column, used[column]))
        used[column] += height
        return true
    }
    // Preserve normal order, including neutral moves, when the complete list fits.
    if (rows.indices.all { place(it, it / split) }) return placed
    used.fill(0)
    placed.clear()

    // Leave room for the last announced charge even when an older move is more
    // effective. A delayed repeat must not push a newer announcement off screen.
    val latest = rows.indices.filter {
        !rows[it].isFast && rows[it].move.lastAnnouncementNanos != null
    }.maxByOrNull { rows[it].move.lastAnnouncementNanos!! }
    val pinned = rows.indices.filter { rows[it].isFast && rows[it].move.isConfirmed }
    if (latest != null && heights[latest] <= available) {
        pinned.singleOrNull()?.let { fast ->
            if (twoColumns || heights[fast] <= available - heights[latest]) place(fast, 0)
        }
        place(latest, if (twoColumns && placed.isNotEmpty()) 1 else 0)
    }

    // Spend remaining space on the current player's weaknesses, or prioritize
    // neutral candidates over resisted alternatives when no weakness is known.
    val threats = rows.indices.filter { rows[it].move.hazardous }
    val priority = compareByDescending<Int> { rows[it].move.effectivenessMultiplier }
        .thenByDescending { rows[it].move.isConfirmed }
    val order = if (threats.isNotEmpty()) {
        threats.sortedWith(priority) + pinned.filterNot { rows[it].move.hazardous }
    } else {
        pinned + rows.indices.filterNot { it in pinned }.sortedWith(priority)
    }
    for (index in order) {
        if (placed.any { it.index == index }) continue
        val column = if (twoColumns && used[1] < used[0]) 1 else 0
        place(index, column)
    }
    return placed
}
