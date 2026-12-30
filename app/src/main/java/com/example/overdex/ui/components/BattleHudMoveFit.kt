package com.example.overdex.ui.components

import com.example.overdex.battle.observation.OverlayMovePossibility
import com.example.overdex.model.PokemonType

internal data class HudMoveRow(
    val move: OverlayMovePossibility,
    val isFast: Boolean,
    /** Nonempty only for a display-only row representing several possible types. */
    val possibleTypes: Set<PokemonType> = emptySet(),
)

/** Preserve all upstream mechanical identities; combine only visible Hidden Power candidates. */
internal fun hudMoveRows(fast: List<OverlayMovePossibility>, charged: List<OverlayMovePossibility>): List<HudMoveRow> {
    val hidden = fast.filter { it.name.equals("Hidden Power", true) ||
        it.name.startsWith("Hidden Power (", true) && it.name.endsWith(")") }
    val variants = hidden.map { it.type }.toSet()
    val resolved = hidden.filter { it.isConfirmed }.singleOrNull()
    var emitted = false
    return fast.mapNotNull { move ->
        if (move !in hidden || variants.size <= 1) HudMoveRow(move, true)
        else if (emitted) null
        else {
            emitted = true
            if (resolved != null) HudMoveRow(resolved, true)
            else HudMoveRow(
                move = hidden.maxBy { it.effectivenessMultiplier }.copy(
                    name = "Hidden Power", isConfirmed = false, isAudioFavored = false,
                    energy = hidden.map { it.energy }.distinct().singleOrNull(),
                ),
                isFast = true, possibleTypes = variants,
            )
        }
    } + charged.map { HudMoveRow(it, false) }
}

/** In a tight dock, give the sprites the smallest readable strip before spending the rest on moves. */
internal fun hudRosterHeightDp(bodyHeight: Float?): Float = when {
    bodyHeight == null || bodyHeight >= 104f -> 46f
    else -> (bodyHeight - 48f).coerceIn(18f, 42f)
}

/** Charged moves normally need more label width than fast moves. */
internal fun hudSplitColumnWidths(contentWidth: Int): Pair<Int, Int> {
    val width = contentWidth.coerceAtLeast(0)
    val fast = (width * .43f).toInt()
    return fast to width - fast
}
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

/** Fixed Fast/Charged columns in the badge corridor. Each independently fills
 * with measured whole rows, including neutral and resisted candidates. */
internal fun fitSplitHudMoves(rows: List<HudMoveRow>, heights: List<Int>, available: Int): List<HudMovePlacement> {
    require(rows.size == heights.size)
    if (available <= 0) return emptyList()
    return (0..1).flatMap { column ->
        val indices = rows.indices.filter { rows[it].isFast == (column == 0) }
        var used = 0
        val ordered = if (indices.sumOf { heights[it] } <= available) indices else indices.sortedWith(
            compareByDescending<Int> { rows[it].move.lastAnnouncementNanos ?: Long.MIN_VALUE }
                .thenByDescending { rows[it].move.isConfirmed }
                .thenByDescending { rows[it].move.effectivenessMultiplier })
        ordered.mapNotNull { i ->
            if (heights[i] > available - used) null else HudMovePlacement(i, column, used).also { used += heights[i] }
        }
    }
}
