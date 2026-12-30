package com.example.overdex.ui.components

import com.example.overdex.battle.observation.OverlayMovePossibility
import com.example.overdex.model.PokemonType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BattleHudMoveFitTest {
    private fun row(multiplier: Double, fast: Boolean = false, confirmed: Boolean = false) =
        HudMoveRow(OverlayMovePossibility("Move", PokemonType.ICE, multiplier, confirmed), fast)

    @Test fun fullListKeepsAllMovesInOrderEvenWithIdenticalLabels() {
        val rows = listOf(row(1.0), row(.625), row(2.56), row(1.6))
        val fit = fitHudMoves(rows, List(4) { 15 }, 30, twoColumns = true)
        assertEquals(rows.indices.toList(), fit.map { it.index })
        assertEquals(listOf(0, 0, 1, 1), fit.map { it.column })
        assertEquals(listOf(0, 15, 0, 15), fit.map { it.top })
    }

    @Test fun overflowPrioritizesWeaknessesAndKeepsConfirmedFastWhenItFits() {
        val rows = listOf(row(1.0, fast = true, confirmed = true), row(.625), row(1.6), row(2.56), row(1.0))
        fun shown(space: Int) = fitHudMoves(rows, List(5) { 15 }, space, false).map { it.index }
        assertEquals(listOf(3), shown(15))
        assertEquals(listOf(3, 2), shown(30))
        assertEquals(listOf(3, 2, 0), shown(45))
        assertEquals(listOf(3, 2, 0), shown(60))
        assertEquals(rows.indices.toList(), shown(75))
    }

    @Test fun noKnownWeaknessKeepsNeutralAheadOfResisted() {
        val rows = listOf(row(.625), row(1.0), row(1.0, confirmed = true))
        assertEquals(listOf(2, 1), fitHudMoves(rows, listOf(16, 16, 16), 32, false).map { it.index })
    }

    @Test fun latestChargeWinsTheSingleChargedRowWithoutLosingTheConfirmedFastMove() {
        val rows = listOf(
            row(1.0, fast = true, confirmed = true),
            HudMoveRow(OverlayMovePossibility("Triple Axel", PokemonType.ICE, 1.6, true, lastAnnouncementNanos = 118L), false),
            HudMoveRow(OverlayMovePossibility("Thunder Punch", PokemonType.ELECTRIC, .625, true, lastAnnouncementNanos = 155L), false),
        )
        fun shown(space: Int, twoColumns: Boolean = false) =
            fitHudMoves(rows, List(3) { 15 }, space, twoColumns).map { it.index }
        assertEquals(listOf(0, 2), shown(30))
        assertEquals(listOf(0, 2), shown(15, twoColumns = true))
        assertEquals(listOf(2), shown(15))
        assertEquals(listOf(0, 1, 2), shown(45))
        val preview = rows.dropLast(1) + HudMoveRow(
            rows.last().move.copy(isConfirmed = false, isAnnouncementPreview = true), false)
        assertEquals(listOf(0, 2), fitHudMoves(preview, List(3) { 15 }, 30, false).map { it.index })
        assertEquals(listOf(1, 0), fitHudMoves(rows, listOf(15, 15, 35), 30, false).map { it.index })
    }

    @Test fun splitHudUsesBothColumnsAndRetainsAllFittingCandidates() {
        val rows = listOf(row(1.0, fast = true, confirmed = true), row(.625, fast = true),
            row(2.56), row(1.6), row(.625), row(1.0))
        val fit = fitSplitHudMoves(rows, List(rows.size) { 15 }, 60)
        assertEquals(rows.indices.toList(), fit.map { it.index })
        assertEquals(listOf(0, 0, 1, 1, 1, 1), fit.map { it.column })
        val compact = fitSplitHudMoves(rows, List(rows.size) { 15 }, 30)
        assertEquals(listOf(0, 1, 2, 3), compact.map { it.index })
        assertTrue(compact.all { it.top + 15 <= 30 })
        val fallback = fitSplitHudMoves(rows, List(rows.size) { 15 }, 15)
        assertEquals(listOf(0, 2), fallback.map { it.index })
    }

    @Test fun wrappedRowsNeverPushAnotherColumnOutsideTheWindow() {
        val rows = listOf(row(1.0), row(1.6), row(2.56), row(1.6), row(1.6), row(1.6))
        val heights = listOf(12, 35, 23, 13, 16, 8)
        val fit = fitHudMoves(rows, heights, 31, true)
        assertEquals(listOf(2, 3, 4, 5), fit.map { it.index })
        assertTrue(fit.all { it.top + heights[it.index] <= 31 })
        assertTrue(fitHudMoves(rows, heights, 7, true).isEmpty())
        assertTrue(fitHudMoves(emptyList(), emptyList(), 20, false).isEmpty())
    }
    @Test fun hiddenPowerVariantsShareAUiRowWithoutChangingThePool() {
        val hidden = listOf(PokemonType.FIRE, PokemonType.ICE, PokemonType.WATER).map { type ->
            OverlayMovePossibility("Hidden Power (${type.name.lowercase().replaceFirstChar { it.uppercase() }})",
                type, if (type == PokemonType.ICE) 1.6 else 1.0, energy = 8)
        }
        val other = OverlayMovePossibility("Tackle", PokemonType.NORMAL, 1.0)
        val charge = OverlayMovePossibility("Ice Beam", PokemonType.ICE, 1.6)
        val rows = hudMoveRows(hidden + other, listOf(charge))
        assertEquals(listOf("Hidden Power", "Tackle", "Ice Beam"), rows.map { it.move.name })
        assertEquals(hidden.map { it.type }.toSet(), rows.first().possibleTypes)
        assertEquals(1.6, rows.first().move.effectivenessMultiplier, .001)
        assertTrue(!rows.first().move.isConfirmed)
        assertEquals(3, hidden.size)
        val one = hudMoveRows(listOf(hidden[1]), listOf(charge)).first()
        assertTrue(one.possibleTypes.isEmpty())
        assertEquals(PokemonType.ICE, one.move.type)
        val confirmed = hudMoveRows(hidden.map { it.copy(isConfirmed = it.type == PokemonType.WATER) }, emptyList()).single()
        assertEquals(PokemonType.WATER, confirmed.move.type)
        assertTrue(confirmed.move.isConfirmed)
        assertTrue(confirmed.possibleTypes.isEmpty())
    }

    @Test fun crampedBadgeBudgetReclaimsRoomForBothColumns() {
        // The 12:05 Moondrop retained window was ~129 physical pixels (43dp).
        val density = 3f
        val body = 43f
        val roster = hudRosterHeightDp(body)
        assertTrue(roster >= 18f)
        val budget = ((body - roster - 2f) * density).toInt()
        val rows = listOf(row(1.0, fast = true), row(1.6), row(.625), row(1.0))
        val placements = fitSplitHudMoves(rows, listOf(39, 39, 39, 39), budget)
        assertEquals(setOf(0, 1), placements.map { it.column }.toSet())
        assertTrue(placements.all { it.top + 39 <= budget })
        val (fast, charged) = hudSplitColumnWidths(391)
        assertTrue(charged > fast)
        assertEquals(391, fast + charged)
    }
}
