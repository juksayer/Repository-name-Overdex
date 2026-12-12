package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.OpponentBattleResource
import com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.forecast.OpponentEnergyHud
import org.junit.Assert.*
import org.junit.Test

class HudOpponentResourcesTest {
    @Test fun `confirmed single drops surface without a name and duplicate deliveries do not reannounce`() {
        val hud = DroidballOverlayPresentation
        hud.reset()
        try {
            hud.beginEnergyForecast("live")
            for (side in ActivePokemonSide.entries) {
                hud.beginEnergyForecast(side.name)
                hud.showCountFaint(side.name, side, 3, 10, false)
                assertNull(hud.namedFaint.value)
                hud.showCountFaint(side.name, side, 2, 20, false)
                val first = requireNotNull(hud.namedFaint.value)
                assertEquals(side, first.side)
                assertNull(first.speciesName)
                hud.showCountFaint(side.name, side, 2, 22, false)
                hud.showCountFaint(side.name, side, 3, 25, false)
                hud.showCountFaint("live", side, 1, 30, false)
                assertSame(first, hud.namedFaint.value)
                hud.showCountFaint(side.name, side, 1, 40, false)
                assertNotSame(first, hud.namedFaint.value)
            }
        } finally {
            hud.reset()
        }
    }

    @Test fun `new match has no old opponent and rejects late previous match reads`() {
        val hud = DroidballOverlayPresentation
        hud.reset()
        try {
            fun species(match: String, name: String, at: Long) =
                hud.recordOpponentSpecies(name, null, emptyList(), emptyList(), observedAtNanos = at, matchId = match)
            hud.beginEnergyForecast("old")
            species("old", "Magikarp", 80)
            assertEquals("Magikarp", hud.opponentSpecies.value.single().speciesName)
            hud.showSessionPhase(DroidballSessionPhase.RESULT)
            assertTrue(hud.opponentSpecies.value.isEmpty())
            species("old", "Blastoise", 400)
            assertTrue(hud.opponentSpecies.value.isEmpty())
            hud.showSessionPhase(DroidballSessionPhase.NAVIGATION_IDLE)
            species("old", "Blastoise", 450)
            assertTrue(hud.opponentSpecies.value.isEmpty())
            hud.beginEnergyForecast("new")
            hud.showSessionPhase(DroidballSessionPhase.COUNTDOWN)
            assertTrue(hud.opponentSpecies.value.isEmpty())
            assertNull(hud.activeOpponentMovePossibilities.value)
            species("old", "Blastoise", 500)
            assertTrue(hud.opponentSpecies.value.isEmpty())
            species("new", "Kyogre", 90)
            assertEquals("Kyogre", hud.opponentSpecies.value.single().speciesName)
        } finally {
            hud.reset()
        }
    }

    @Test fun `same count fallback does not hide a native drop and zero never renders`() {
        val hud = DroidballOverlayPresentation
        hud.reset()
        try {
            hud.beginEnergyForecast("current")
            fun count(value: Int, at: Long, match: String = "current") = hud.recordMatchOpponentResources(
                match, OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, value, 3), at,
            )
            count(3, 10)
            count(3, 50)
            count(2, 30)
            count(1, 70, "previous")
            count(0, 80)
            count(3, 100)
            assertEquals(2, hud.opponentResources.value.pokeBalls)
            assertEquals(30L, hud.opponentResources.value.pokeBallsSourceAtNanos)
            assertNull(hud.namedFaint.value)
        } finally {
            hud.reset()
        }
    }

    @Test fun `named faint has a side and is independently withdrawn without changing count`() {
        val hud = DroidballOverlayPresentation
        hud.reset()
        try {
            hud.beginEnergyForecast("live")
            hud.recordMatchOpponentResources("live",
                OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, 1, 3), 1)
            hud.presentMatchFaints("old", ActivePokemonSide.OPPONENT, setOf("Tinkaton"))
            assertNull(hud.namedFaint.value)
            hud.presentMatchFaints("live", ActivePokemonSide.PLAYER, setOf("Camerupt"))
            val shown = requireNotNull(hud.namedFaint.value)
            assertEquals(ActivePokemonSide.PLAYER, shown.side)
            assertEquals("Camerupt", shown.speciesName)
            hud.presentMatchFaints("live", ActivePokemonSide.PLAYER, setOf("Camerupt"))
            assertEquals(shown, hud.namedFaint.value)
            hud.presentMatchFaints("live", ActivePokemonSide.PLAYER, emptySet())
            assertNull(hud.namedFaint.value)
            assertEquals(1, hud.opponentResources.value.pokeBalls)
        } finally {
            hud.reset()
        }
    }

    @Test fun `faints and species changes do not overwrite witnessed counts`() {
        DroidballOverlayPresentation.reset()
        fun balls(n: Int, at: Long) = DroidballOverlayPresentation.recordOpponentResources(
            OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, n, 3), at)
        fun species(name: String, at: Long) = DroidballOverlayPresentation.recordOpponentSpecies(
            name, null, emptyList(), emptyList(), observedAtNanos = at)
        balls(3, 85)
        species("Mankey", 86)
        balls(2, 98)
        DroidballOverlayPresentation.markOpponentFainted("Mankey")
        DroidballOverlayPresentation.markOpponentFainted("Mankey")
        balls(3, 90)
        species("Hitmonlee", 100)
        assertEquals(2, DroidballOverlayPresentation.opponentResources.value.pokeBalls)
        assertTrue(DroidballOverlayPresentation.opponentSpecies.value.first { it.speciesName == "Mankey" }.isFainted)
    }

    @Test fun `an archived match cannot overwrite the next match forecast`() {
        val old = com.example.overdex.battle.forecast.OpponentEnergyEstimate(
            "Sealeo", "Water Gun", 40, 10, 2, 20, false, false, 0, false)
        DroidballOverlayPresentation.beginEnergyForecast("old")
        DroidballOverlayPresentation.beginEnergyForecast("new")
        DroidballOverlayPresentation.setOpponentEnergyHud("old", OpponentEnergyHud(old, setOf("VAPOREON")))
        assertEquals(OpponentEnergyHud(), DroidballOverlayPresentation.opponentEnergyHud.value)
        DroidballOverlayPresentation.setOpponentEnergyHud("new", OpponentEnergyHud(old.copy(energy = 10)))
        assertEquals(10, DroidballOverlayPresentation.opponentEnergyHud.value.active!!.energy)
        DroidballOverlayPresentation.reset()
        DroidballOverlayPresentation.setOpponentEnergyHud("new", OpponentEnergyHud(old))
        assertEquals(OpponentEnergyHud(), DroidballOverlayPresentation.opponentEnergyHud.value)
    }
    @Test fun `witnessed counts accept newer readings and reset for the next match`() {
        DroidballOverlayPresentation.reset()
        assertNull(DroidballOverlayPresentation.opponentResources.value.pokeBalls)
        assertFalse(DroidballOverlayPresentation.battleBadgeSeen.value)
        fun balls(n: Int, at: Long) = DroidballOverlayPresentation.recordOpponentResources(
            OpponentBattleResourceCountMeasured(OpponentBattleResource.POKE_BALLS, n, 3), at)
        balls(3, 1); balls(2, 3); balls(3, 2)
        assertEquals(2, DroidballOverlayPresentation.opponentResources.value.pokeBalls)
        DroidballOverlayPresentation.recordOpponentResources(
            OpponentBattleResourceCountMeasured(OpponentBattleResource.SHIELDS, 1, 2), 2)
        assertEquals(1, DroidballOverlayPresentation.opponentResources.value.shields)
        assertTrue(DroidballOverlayPresentation.battleBadgeSeen.value)
        // A camera/QTE phase does not clear the last observed resources.
        DroidballOverlayPresentation.showBattleHud()
        assertEquals(2, DroidballOverlayPresentation.opponentResources.value.pokeBalls)
        DroidballOverlayPresentation.reset()
        assertEquals(HudOpponentResources(), DroidballOverlayPresentation.opponentResources.value)
        assertFalse(DroidballOverlayPresentation.battleBadgeSeen.value)
    }
}
