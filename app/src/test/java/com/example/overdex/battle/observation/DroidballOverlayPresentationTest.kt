package com.example.overdex.battle.observation

import com.example.overdex.data.matchup.TypeEffectivenessEngine
import com.example.overdex.model.Effectiveness
import com.example.overdex.model.Pokemon
import com.example.overdex.model.PokemonType
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DroidballOverlayPresentationTest {
    @Before fun beginWithNoDisplayPermission() {
        DroidballOverlayPresentation.reset()
    }

    @Test fun `incoming ground damage agrees with the Pokedex and Team Review when the defender changes`() {
        val ground = PokemonType.GROUND
        val hud = DroidballOverlayPresentation
        hud.recordOpponentSpecies("Rhyperior", 464, listOf("Mud-Slap" to ground), listOf("Earthquake" to ground))
        val defenders = listOf(
            listOf(PokemonType.POISON, PokemonType.FLYING) to 0.625, // Golbat
            listOf(PokemonType.GRASS) to 0.625, // Ordinary resistance
            listOf(PokemonType.GRASS, PokemonType.POISON) to 1.0, // Weakness cancels resistance
            listOf(PokemonType.FLYING) to 0.390625,
        )
        for ((types, expected) in defenders) {
            val defender = Pokemon(1, "defender", types, "", fastMoves = emptyList(), chargedMoves = emptyList())
            val detail = defender.getWeaknesses()
            assertEquals(expected, detail.getOrDefault(ground, 1.0), 0.0)
            assertEquals(expected != 1.0, ground in detail)
            val expectedRating = when (expected) {
                1.0 -> Effectiveness.NEUTRAL
                0.390625 -> Effectiveness.IMMUNE
                else -> Effectiveness.NOT_VERY_EFFECTIVE
            }
            assertEquals(expectedRating, TypeEffectivenessEngine.getEffectiveness(ground, types))
            hud.setActivePlayerTypes(types)
            val incoming = requireNotNull(hud.activeOpponentMovePossibilities.value)
            assertEquals(expected, incoming.fastMoves.single().effectivenessMultiplier, 0.0)
            assertEquals(expected, incoming.chargedMoves.single().effectivenessMultiplier, 0.0)
        }
    }

    @Test fun `charge text protection is presentation only and clears on terminal phase or reset`() {
        val p = DroidballOverlayPresentation
        p.recordOpponentSpecies("Sneasel", 215,
            listOf("Snarl" to PokemonType.DARK), listOf("Ice Punch" to PokemonType.ICE))
        p.showBattleHud(userRequested = true)
        p.recordBattleBadgePresent()
        val roster = p.opponentSpecies.value
        val moves = p.activeOpponentMovePossibilities.value
        p.setChargeTextProtection(true)
        assertTrue(p.chargeTextProtected.value)
        assertEquals(roster, p.opponentSpecies.value)
        assertEquals(moves, p.activeOpponentMovePossibilities.value)
        assertTrue(p.expanded.value)
        p.setChargeTextProtection(false)
        assertFalse(p.chargeTextProtected.value)
        p.setChargeTextProtection(true)
        p.showSessionPhase(DroidballSessionPhase.RESULT)
        assertFalse(p.chargeTextProtected.value)
        p.setChargeTextProtection(true)
        p.showSessionPhase(DroidballSessionPhase.ENDED)
        assertFalse(p.chargeTextProtected.value)
        p.setChargeTextProtection(true)
        p.reset()
        assertFalse(p.chargeTextProtected.value)
    }

    @Test fun `battle layout hints without an accepted Match Start keep an unopened panel hidden`() {
        DroidballOverlayPresentation.showTeamSelectScan()
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showBattleHud()
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
        DroidballOverlayPresentation.recordBattleBadgePresent()
        for (phase in listOf(
            DroidballSessionPhase.COUNTDOWN,
            DroidballSessionPhase.BATTLE_ACTIVE,
        )) {
            DroidballOverlayPresentation.showSessionPhase(phase)
            assertFalse(DroidballOverlayPresentation.panelAllowed.value)
            assertFalse(DroidballOverlayPresentation.expanded.value)
        }

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.RESULT)
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        assertEquals(DroidballOverlayMode.RESULT, DroidballOverlayPresentation.mode.value)
    }

    @Test fun `accepted Match Start opens a forgotten Droidball with or without an earlier native badge`() {
        for (badgeSeen in listOf(false, true)) {
            val p = DroidballOverlayPresentation
            p.reset()
            p.showTeamSelectScan()
            p.showBattleHud()
            if (badgeSeen) p.recordBattleBadgePresent()
            assertFalse(p.panelAllowed.value)
            assertFalse(p.expanded.value)

            p.showStartedMatch("match-a")
            p.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
            assertTrue(p.panelAllowed.value)
            assertTrue(p.expanded.value)
            assertEquals(DroidballOverlayMode.BATTLE_HUD, p.mode.value)
            assertEquals(badgeSeen, p.battleBadgeSeen.value)
            assertEquals(if (badgeSeen) DroidballOverlayMode.BATTLE_HUD else DroidballOverlayMode.BATTLE_READY,
                battleOverlayDisplayMode(p.mode.value, p.battleBadgeSeen.value))

            p.recordBattleBadgePresent()
            p.showBattleHud()
            assertTrue(p.expanded.value)
            assertEquals(DroidballOverlayMode.BATTLE_HUD, battleOverlayDisplayMode(p.mode.value, p.battleBadgeSeen.value))
        }
    }

    @Test fun `Match Start also opens a manually collapsed prebattle display`() {
        val p = DroidballOverlayPresentation
        p.showBattleHud(userRequested = true)
        p.toggleExpanded()
        assertFalse(p.expanded.value)
        p.showStartedMatch("match-a")
        assertTrue(p.expanded.value)
        p.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        assertTrue(p.expanded.value)
    }

    @Test fun `manual collapse after Match Start survives duplicate start and automatic battle updates`() {
        for (badgeSeen in listOf(false, true)) {
            val p = DroidballOverlayPresentation
            p.reset()
            if (badgeSeen) p.recordBattleBadgePresent()
            p.showStartedMatch("match-a")
            p.toggleExpanded()
            assertFalse(p.expanded.value)
            p.showStartedMatch("match-a")
            p.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
            p.recordBattleBadgePresent()
            p.showBattleHud()
            p.showAcceptedTeamSelect()
            assertFalse(p.expanded.value)
            assertEquals(DroidballOverlayMode.BATTLE_HUD, p.mode.value)
            p.showSessionPhase(DroidballSessionPhase.RESULT)
            assertTrue(p.expanded.value)

            p.toggleExpanded()
            p.showSessionPhase(DroidballSessionPhase.RESULT)
            p.showBattleHud()
            p.showAcceptedTeamSelect()
            assertFalse(p.expanded.value)
            assertEquals(DroidballOverlayMode.RESULT, p.mode.value)
        }
    }

    @Test fun `a new Match can open again while old start delivery cannot override navigation`() {
        val p = DroidballOverlayPresentation
        p.showStartedMatch("match-a")
        p.toggleExpanded()
        p.showNavigationIdle()
        p.showStartedMatch("match-a")
        assertEquals(DroidballOverlayMode.PRE_BATTLE, p.mode.value)
        assertFalse(p.expanded.value)
        p.showStartedMatch("match-b")
        assertEquals(DroidballOverlayMode.BATTLE_HUD, p.mode.value)
        assertTrue(p.expanded.value)

        p.reset()
        p.showBattleHud()
        p.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        assertFalse(p.panelAllowed.value)
        assertFalse(p.expanded.value)
    }

    @Test fun `accepted Team Select reveals setup but clears the menu while awaiting battle badges`() {
        // A phase notification is not the accepted screen observation.
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        assertEquals(DroidballOverlayMode.TEAM_SELECT, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showBattleHud()
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.recordBattleBadgePresent()
        assertTrue(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.RESULT)
        assertEquals(DroidballOverlayMode.RESULT, DroidballOverlayPresentation.mode.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.toggleExpanded()
        assertFalse(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `an explicit HUD request opens without a Team Select observation`() {
        DroidballOverlayPresentation.showBattleHud(userRequested = true)
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.toggleExpanded()
        assertFalse(DroidballOverlayPresentation.expanded.value)
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        DroidballOverlayPresentation.toggleExpanded()
        assertTrue(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `reset revokes panel permission and a rescan cannot restore it`() {
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.showTeamSelectScan()
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.reset()
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)

        DroidballOverlayPresentation.showTeamSelectScan()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `late automatic phases cannot grant display permission or discard a requested HUD layout`() {
        DroidballOverlayPresentation.showBattleHud()
        for (phase in listOf(
            DroidballSessionPhase.NAVIGATION_IDLE,
            DroidballSessionPhase.SEEKING_TEAM_SELECT,
            DroidballSessionPhase.TEAM_SELECT_ACTIVE,
            DroidballSessionPhase.CALIBRATING,
        )) {
            DroidballOverlayPresentation.showSessionPhase(phase)
            assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
            assertFalse(DroidballOverlayPresentation.panelAllowed.value)
            assertFalse(DroidballOverlayPresentation.expanded.value)
        }
    }

    @Test fun `hidden panels keep recognition state available for the later user tap`() {
        DroidballOverlayPresentation.showBattleHud()
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215,
            listOf("Ice Shard" to PokemonType.ICE), listOf("Foul Play" to PokemonType.DARK))
        DroidballOverlayPresentation.recordOpponentChargedMove("Sneasel", "Foul Play")
        assertFalse(DroidballOverlayPresentation.expanded.value)
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertEquals("Sneasel", DroidballOverlayPresentation.opponentSpecies.value.single().speciesName)
        assertTrue(DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.single().isConfirmed)

        DroidballOverlayPresentation.toggleExpanded()
        assertTrue(DroidballOverlayPresentation.expanded.value)
        assertTrue(DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.single().isConfirmed)
    }

    @Test fun `audio favorite keeps alternatives and never receives a confirmation checkmark`() {
        val moves = listOf("Dragon Breath" to PokemonType.DRAGON, "Iron Tail" to PokemonType.STEEL)
        DroidballOverlayPresentation.recordOpponentSpecies("Dragonair", 148, moves, emptyList())
        DroidballOverlayPresentation.recordOpponentFastMoveCandidates("Dragonair", moves.map { it.first }, "Dragon Breath")
        val shown = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves
        assertEquals(2, shown.size)
        assertEquals("Dragon Breath", shown.single { it.isAudioFavored }.name)
        assertTrue(shown.none { it.isConfirmed })
        DroidballOverlayPresentation.recordOpponentFastMoveCandidates("Dragonair", moves.map { it.first })
        assertTrue(DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.none { it.isAudioFavored })
        DroidballOverlayPresentation.recordOpponentFastMoveCandidates("Dragonair", moves.map { it.first }, "Dragon Breath")
        DroidballOverlayPresentation.recordOpponentSpecies("Other", 1, moves, emptyList())
        assertTrue(DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.none { it.isAudioFavored })
        DroidballOverlayPresentation.recordOpponentSpecies("Dragonair", 148, moves, emptyList())
        DroidballOverlayPresentation.recordOpponentFastMoveCandidates("Dragonair", moves.map { it.first }, "Dragon Breath")
        DroidballOverlayPresentation.recordOpponentFastMove(com.example.overdex.battle.custody.FastMoveIdentified(
            com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT, "Dragonair", "Dragon Breath", 500_000_000, null, 0, "AUDIO_REFERENCE"))
        val confirmed = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single()
        assertTrue(confirmed.isConfirmed)
        assertEquals(false, confirmed.isAudioFavored)
    }

    @Test fun `an explicit early HUD request displays ready until a native badge arrives`() {
        DroidballOverlayPresentation.reset()
        DroidballOverlayPresentation.showBattleHud(userRequested = true)
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
        assertFalse(DroidballOverlayPresentation.battleBadgeSeen.value)
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertTrue(DroidballOverlayPresentation.expanded.value)
        assertEquals(DroidballOverlayMode.BATTLE_READY, battleOverlayDisplayMode(
            DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
        DroidballOverlayPresentation.recordBattleBadgePresent()
        assertEquals(DroidballOverlayMode.BATTLE_HUD, battleOverlayDisplayMode(
            DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
    }

    @Test fun `an accepted resource count also promotes the ready display to the battle HUD`() {
        DroidballOverlayPresentation.showBattleHud(userRequested = true)
        DroidballOverlayPresentation.recordOpponentResources(
            com.example.overdex.battle.custody.OpponentBattleResourceCountMeasured(
                com.example.overdex.battle.custody.OpponentBattleResource.POKE_BALLS, 3, 3),
            1_000L,
        )
        assertEquals(DroidballOverlayMode.BATTLE_HUD, battleOverlayDisplayMode(
            DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
        assertTrue(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `late Team Select acceptance preserves a ready request and its visibility`() {
        for (hidden in listOf(false, true)) {
            DroidballOverlayPresentation.reset()
            DroidballOverlayPresentation.showBattleHud(userRequested = true)
            if (hidden) DroidballOverlayPresentation.toggleExpanded()
            DroidballOverlayPresentation.showAcceptedTeamSelect()
            DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)
            assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
            assertEquals(DroidballOverlayMode.BATTLE_READY, battleOverlayDisplayMode(
                DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
            assertTrue(DroidballOverlayPresentation.panelAllowed.value)
            assertEquals(!hidden, DroidballOverlayPresentation.expanded.value)
        }
    }

    @Test fun `late accepted Team Select authorizes the pending battle HUD without reopening setup`() {
        DroidballOverlayPresentation.showBattleHud()
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        assertEquals(DroidballOverlayMode.BATTLE_READY, battleOverlayDisplayMode(
            DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.recordBattleBadgePresent()
        assertTrue(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `explicit navigation rescan and reset clear a pending ready display`() {
        for ((clear, expected) in listOf(
            DroidballOverlayPresentation::showNavigationIdle to DroidballOverlayMode.PRE_BATTLE,
            DroidballOverlayPresentation::showTeamSelectScan to DroidballOverlayMode.SEEKING_TEAM_SELECT,
            DroidballOverlayPresentation::reset to DroidballOverlayMode.PRE_BATTLE,
        )) {
            DroidballOverlayPresentation.showBattleHud(userRequested = true)
            clear()
            assertEquals(expected, battleOverlayDisplayMode(
                DroidballOverlayPresentation.mode.value, DroidballOverlayPresentation.battleBadgeSeen.value))
            assertFalse(DroidballOverlayPresentation.battleBadgeSeen.value)
        }
    }

    @Test fun `explicit navigation and rescan clear a wrongly opened badge without a relaunch`() {
        for ((reset, mode) in listOf(
            DroidballOverlayPresentation::showNavigationIdle to DroidballOverlayMode.PRE_BATTLE,
            DroidballOverlayPresentation::showTeamSelectScan to DroidballOverlayMode.SEEKING_TEAM_SELECT,

        )) {
            DroidballOverlayPresentation.recordBattleBadgePresent()
            DroidballOverlayPresentation.showBattleHud()
            reset()
            assertEquals(mode, DroidballOverlayPresentation.mode.value)
            assertEquals(false, DroidballOverlayPresentation.battleBadgeSeen.value)
        }
    }

    @Test fun `resolved fast moves receive checkmarks and survive a switch`() {
        val moves = listOf("Quick Attack" to PokemonType.NORMAL, "Spark" to PokemonType.ELECTRIC)
        DroidballOverlayPresentation.recordOpponentSpecies("Plusle", 311, moves, emptyList())
        fun identity(name: String, species: String = "Plusle", basis: String = "EFFECTIVENESS_TEXT") =
            com.example.overdex.battle.custody.FastMoveIdentified(
                com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT, species, name,
                1_000_000_000L, null, 0, basis)
        DroidballOverlayPresentation.recordOpponentFastMove(identity("Quick Attack", basis = "HIGHER_ENERGY_TIE_BREAK_ASSUMPTION"))
        assertEquals(2, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.size)
        assertEquals(false, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.any { it.isConfirmed })
        DroidballOverlayPresentation.recordOpponentFastMove(identity("Spark"))
        val confirmed = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single()
        assertEquals("Spark", confirmed.name)
        assertEquals(true, confirmed.isConfirmed)
        DroidballOverlayPresentation.recordOpponentSpecies("Electrode", 101, listOf("Volt Switch" to PokemonType.ELECTRIC), emptyList())
        // Late Plusle evidence cannot mark Electrode's move as confirmed.
        DroidballOverlayPresentation.recordOpponentFastMove(identity("Spark"))
        assertEquals(false, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single().isConfirmed)
        DroidballOverlayPresentation.recordOpponentSpecies("Plusle", 311, moves, emptyList())
        assertEquals(true, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single().isConfirmed)
        DroidballOverlayPresentation.recordOpponentFastMoveCandidates("Plusle", listOf("Quick Attack"))
        assertEquals("Spark", DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single().name)
        assertEquals(true, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single().isConfirmed)
        DroidballOverlayPresentation.recordOpponentFastMove(identity("Quick Attack"))
        assertEquals("Quick Attack", DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.fastMoves.single().name)
    }

    @Test fun `late setup cannot render over countdown and stale badges cannot restore a wider move list`() {
        val p = DroidballOverlayPresentation
        p.showAcceptedTeamSelect()
        p.showBattleHud()
        p.showStartedMatch("battle")
        p.showAcceptedTeamSelect()
        fun canRender() = com.example.overdex.ui.components.battleOverlayPanelAvailable(
            battleOverlayDisplayMode(p.mode.value, p.battleBadgeSeen.value), p.setupHidden.value)
        assertFalse(canRender())
        p.recordBattleBadgePresent()
        assertTrue(canRender())
        val water = listOf("Water Gun" to PokemonType.WATER, "Powder Snow" to PokemonType.ICE)
        p.recordOpponentSpecies("Sealeo", 364, water, emptyList(), observedAtNanos = 100)
        p.recordOpponentSpecies("Vaporeon", 134, water.take(1), emptyList(), observedAtNanos = 200)
        p.recordOpponentFastMove(com.example.overdex.battle.custody.FastMoveIdentified(
            com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT, "Vaporeon", "Water Gun",
            500_000_000, null, 0, "AUDIO_REFERENCE"))
        p.recordOpponentSpecies("Sealeo", 364, water, emptyList(), observedAtNanos = 150)
        p.showAcceptedTeamSelect()
        assertTrue(p.battleBadgeSeen.value)
        assertEquals("Vaporeon", p.activeOpponentMovePossibilities.value!!.speciesName)
        assertTrue(p.activeOpponentMovePossibilities.value!!.fastMoves.single().isConfirmed)
    }

    @Test fun readinessUsesEnergyCostAndOneWholeFastMove() {
        assertEquals(HudChargeReadiness.BUILDING, hudChargeReadiness(50, 39, 10))
        assertEquals(HudChargeReadiness.ONE_FAST_MOVE_AWAY, hudChargeReadiness(50, 40, 10))
        assertEquals(HudChargeReadiness.READY, hudChargeReadiness(50, 50, 10))
        assertEquals(HudChargeReadiness.BUILDING, hudChargeReadiness(50, null, 10))
        assertEquals(HudChargeReadiness.BUILDING, hudChargeReadiness(50, 40, null))
        assertEquals(HudChargeReadiness.READY, hudChargeReadiness(50, 60, null))
        assertEquals(HudChargeReadiness.BUILDING, hudChargeReadiness(101, 95, 20))
    }

    @Test fun confirmedFastMoveMatchesPunctuationAndPublishesEnergy() {
        DroidballOverlayPresentation.recordOpponentSpecies("Example", 1,
            listOf("Lock-On" to PokemonType.NORMAL), listOf("Body Slam" to PokemonType.NORMAL),
            moveEnergy = mapOf("Lock-On" to 5, "Body Slam" to 35))
        DroidballOverlayPresentation.recordOpponentFastMove(com.example.overdex.battle.custody.FastMoveIdentified(
            com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT, "Example", "Lock On",
            500_000_000L, null, 0, "AUDIO_REFERENCE"))
        val moves = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!
        assertTrue(moves.fastMoves.single().isConfirmed)
        assertEquals(5, moves.fastMoves.single().energy)
        assertEquals(35, moves.chargedMoves.single().energy)
    }

    @Test fun `party departure dismisses setup and delayed evidence cannot cover countdown again`() {
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.dismissTeamSelectForBattle()
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showBattleHud()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.COUNTDOWN)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        assertFalse(DroidballOverlayPresentation.battleBadgeSeen.value)
        DroidballOverlayPresentation.recordBattleBadgePresent()
        assertTrue(DroidballOverlayPresentation.expanded.value)
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
    }

    @Test fun `party departure before delayed screen acceptance keeps the first menu hidden`() {
        DroidballOverlayPresentation.showTeamSelectScan()
        val monitor = TeamSelectMenuDepartureMonitor()
        val scope = TeamSelectMenuScope("late-party", 0L)
        for ((at, visible) in listOf(100_000_000L to true, 200_000_000L to false, 300_000_000L to false)) {
            assertTrue(monitor.shouldSample(scope, at))
            if (monitor.observe(at, visible)) DroidballOverlayPresentation.dismissTeamSelectForBattle()
        }
        assertFalse(DroidballOverlayPresentation.panelAllowed.value)
        // OCR of the earlier party frame finishes only after its surface left.
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)
        assertTrue(DroidballOverlayPresentation.panelAllowed.value)
        assertFalse(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `an explicit hide while waiting survives badge arrival and repeated automatic cues`() {
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.showBattleHud(userRequested = true)
        DroidballOverlayPresentation.toggleExpanded()
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.COUNTDOWN)
        DroidballOverlayPresentation.recordBattleBadgePresent()
        DroidballOverlayPresentation.showBattleHud()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.toggleExpanded()
        assertTrue(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `manual HUD arming collapses setup before badges or countdown recognition`() {
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        DroidballOverlayPresentation.showBattleHud(userRequested = true)
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.COUNTDOWN)
        assertFalse(DroidballOverlayPresentation.expanded.value)
        DroidballOverlayPresentation.showAcceptedTeamSelect()
        assertFalse(DroidballOverlayPresentation.expanded.value)
        // A deliberate tap can still inspect the menu while waiting.
        DroidballOverlayPresentation.toggleExpanded()
        assertTrue(DroidballOverlayPresentation.expanded.value)
    }

    @Test fun `an explicit new scan or navigation can display setup after a departed party`() {
        for (next in listOf(DroidballOverlayPresentation::showTeamSelectScan,
            DroidballOverlayPresentation::showNavigationIdle)) {
            DroidballOverlayPresentation.reset()
            DroidballOverlayPresentation.showAcceptedTeamSelect()
            DroidballOverlayPresentation.dismissTeamSelectForBattle()
            next()
            DroidballOverlayPresentation.showAcceptedTeamSelect()
            assertTrue(DroidballOverlayPresentation.expanded.value)
            assertEquals(DroidballOverlayMode.TEAM_SELECT, DroidballOverlayPresentation.mode.value)
        }
    }

    @After
    fun resetPresentation() {
        DroidballOverlayPresentation.reset()
    }

    @Test
    fun `maps session phases to their matching overlay layouts`() {
        DroidballOverlayPresentation.reset()
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.NAVIGATION_IDLE)
        assertEquals(DroidballOverlayMode.PRE_BATTLE, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.SEEKING_TEAM_SELECT)
        assertEquals(DroidballOverlayMode.SEEKING_TEAM_SELECT, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)
        assertEquals(DroidballOverlayMode.TEAM_SELECT, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.COUNTDOWN)
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.RESULT)
        assertEquals(DroidballOverlayMode.RESULT, DroidballOverlayPresentation.mode.value)
    }

    @Test
    fun `stale prebattle phases cannot close a HUD opened by battle evidence`() {
        DroidballOverlayPresentation.reset()
        DroidballOverlayPresentation.showBattleHud()

        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.NAVIGATION_IDLE)
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.SEEKING_TEAM_SELECT)
        DroidballOverlayPresentation.showSessionPhase(DroidballSessionPhase.TEAM_SELECT_ACTIVE)

        assertEquals(DroidballOverlayMode.BATTLE_HUD, DroidballOverlayPresentation.mode.value)
    }

    @Test
    fun `keeps configured team distinct from inferred Team Select testimony`() {
        DroidballOverlayPresentation.reset()

        DroidballOverlayPresentation.setConfiguredPlayerTeam(listOf("Pikachu", "Sealeo", "Vaporeon"))

        assertEquals(
            listOf("Pikachu", "Sealeo", "Vaporeon"),
            DroidballOverlayPresentation.configuredPlayerTeam.value,
        )
        assertEquals(List(3) { null }, DroidballOverlayPresentation.inferredPlayerTeam.value)
        assertEquals(false, DroidballOverlayPresentation.playerTeamConfirmed.value)
        DroidballOverlayPresentation.reset()
    }

    @Test
    fun `keeps a species ID with the opponent evidence for offline sprite rendering`() {
        DroidballOverlayPresentation.clearOpponentSpecies()
        DroidballOverlayPresentation.recordOpponentSpecies(
            speciesName = "Turtonator",
            speciesId = 776,
            possibleFastMoves = emptyList(),
            possibleChargedMoves = emptyList()
        )

        assertEquals(listOf(ObservedOpponentSpecies("Turtonator", 776)), DroidballOverlayPresentation.opponentSpecies.value)
    }

    @Test
    fun `marks the active opponent sprite fainted despite repeated identity evidence`() {
        DroidballOverlayPresentation.clearOpponentSpecies()
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), emptyList())

        DroidballOverlayPresentation.markOpponentFainted()

        assertEquals(true, DroidballOverlayPresentation.opponentSpecies.value.single().isFainted)
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), emptyList())
        assertEquals(true, DroidballOverlayPresentation.opponentSpecies.value.single().isFainted)
    }

    @Test
    fun `visual identity confirms or corrects a recent provisional cry without consuming a team cell`() {
        DroidballOverlayPresentation.clearOpponentSpecies()
        DroidballOverlayPresentation.recordOpponentSpecies(
            "Honedge", 679, emptyList(), emptyList(), provisional = true, observedAtNanos = 1_000_000_000L
        )

        DroidballOverlayPresentation.recordOpponentSpecies(
            "Sneasel", 215, emptyList(), emptyList(), provisional = false, observedAtNanos = 2_000_000_000L
        )

        assertEquals(
            listOf(ObservedOpponentSpecies("Sneasel", 215, observedAtNanos = 2_000_000_000L)),
            DroidballOverlayPresentation.opponentSpecies.value,
        )
    }

    @Test
    fun `candidate evidence removes impossible fast moves and can be revised`() {
        DroidballOverlayPresentation.recordOpponentSpecies(
            speciesName = "Sealeo",
            speciesId = 364,
            possibleFastMoves = listOf(
                "Water Gun" to PokemonType.WATER,
                "Powder Snow" to PokemonType.ICE,
            ),
            possibleChargedMoves = emptyList(),
        )

        DroidballOverlayPresentation.recordOpponentFastMoveCandidates(
            speciesName = "Sealeo",
            moveNames = listOf("Water Gun"),
        )
        assertEquals(
            listOf("Water Gun"),
            DroidballOverlayPresentation.activeOpponentMovePossibilities.value
                ?.fastMoves
                ?.map { it.name },
        )

        DroidballOverlayPresentation.recordOpponentFastMoveCandidates(
            speciesName = "Sealeo",
            moveNames = listOf("Water Gun", "Powder Snow"),
        )
        assertEquals(
            listOf("Water Gun", "Powder Snow"),
            DroidballOverlayPresentation.activeOpponentMovePossibilities.value
                ?.fastMoves
                ?.map { it.name },
        )
    }

    @Test fun `pending banner can be corrected without using a charged slot or erasing a newer preview`() {
        val hud = DroidballOverlayPresentation
        hud.beginEnergyForecast("pixel")
        hud.recordOpponentSpecies("Lopunny", 428, emptyList(), listOf(
            "Triple Axel" to PokemonType.ICE, "Thunder Punch" to PokemonType.ELECTRIC,
            "Fire Punch" to PokemonType.FIRE,
        ), observedAtNanos = 95L)
        fun moves() = hud.activeOpponentMovePossibilities.value!!.chargedMoves
        fun preview() = moves().singleOrNull { it.isAnnouncementPreview }?.name
        hud.previewOpponentChargedMove("Lopunny", "Fire Punch", 96L, "pixel")
        assertEquals("Fire Punch", preview())
        assertTrue(moves().none { it.isConfirmed })
        hud.retireOpponentChargePreview(96L, "pixel")
        hud.previewOpponentChargedMove("Lopunny", "Fire Punch", 96L, "pixel")
        assertNull(preview())
        hud.previewOpponentChargedMove("Lopunny", "Triple Axel", 118L, "pixel")
        hud.previewOpponentChargedMove("Lopunny", "Thunder Punch", 145L, "pixel")
        hud.previewOpponentChargedMove("Lopunny", "Triple Axel", 119L, "pixel")
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 118L, "pixel")
        hud.retireOpponentChargePreview(119L, "pixel")
        hud.retireOpponentChargePreview(200L, "other")
        assertEquals("Thunder Punch", preview())
        assertEquals("Triple Axel", moves().single { it.isConfirmed }.name)
        assertEquals(3, moves().size)
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 145L, "pixel")
        assertNull(preview())
        assertEquals(listOf("Triple Axel", "Thunder Punch"), moves().map { it.name })
        assertTrue(moves().all { it.isConfirmed })
        hud.previewOpponentChargedMove("Lopunny", "Thunder Punch", 155L, "pixel")
        assertEquals("Thunder Punch", preview())
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 145L, "pixel")
        assertEquals(155L, moves().single { it.isAnnouncementPreview }.lastAnnouncementNanos)
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 155L, "pixel")
        assertNull(preview())
        hud.previewOpponentChargedMove("Lopunny", "Triple Axel", 120L, "pixel")
        assertNull(preview())
    }

    @Test fun `preview needs one current row and cannot cross a switch faint or match boundary`() {
        val hud = DroidballOverlayPresentation
        hud.beginEnergyForecast("pixel")
        val moves = listOf("Triple Axel" to PokemonType.ICE)
        fun show(at: Long, rows: List<Pair<String, PokemonType>> = moves) =
            hud.recordOpponentSpecies("Lopunny", 428, emptyList(), rows, observedAtNanos = at)
        fun preview(at: Long) = hud.previewOpponentChargedMove("Lopunny", "Triple Axel", at, "pixel")
        fun visible() = hud.activeOpponentMovePossibilities.value?.chargedMoves.orEmpty().any { it.isAnnouncementPreview }
        show(90L, moves + moves)
        preview(91L)
        assertFalse(visible())
        show(95L)
        hud.previewOpponentChargedMove("Lopunny", "Flame Charge", 96L, "pixel")
        hud.previewOpponentChargedMove("Other", "Triple Axel", 97L, "pixel")
        hud.previewOpponentChargedMove("Lopunny", "Triple Axel", 98L, "other")
        assertFalse(visible())
        preview(100L)
        assertTrue(visible())
        hud.recordOpponentSpecies("Mimikyu", 778, emptyList(), moves, observedAtNanos = 120L)
        assertFalse(visible())
        show(130L)
        preview(119L)
        assertFalse(visible())
        preview(135L)
        assertTrue(visible())
        hud.markOpponentFainted("Lopunny")
        hud.reconcileOpponentFaints(emptySet())
        assertFalse(visible())
        preview(140L)
        assertTrue(visible())
        hud.showSessionPhase(DroidballSessionPhase.RESULT)
        assertFalse(visible())
        hud.beginEnergyForecast("next")
        hud.showSessionPhase(DroidballSessionPhase.BATTLE_ACTIVE)
        show(180L)
        preview(190L)
        assertFalse(visible())
    }

    @Test fun `older repeats cannot take the visible charge slot from a later announcement`() {
        val hud = DroidballOverlayPresentation
        val moves = listOf("Triple Axel" to PokemonType.ICE, "Thunder Punch" to PokemonType.ELECTRIC)
        hud.beginEnergyForecast("pixel")
        hud.recordOpponentSpecies("Lopunny", 428, emptyList(), moves)
        fun times() = hud.activeOpponentMovePossibilities.value!!.chargedMoves.map { it.lastAnnouncementNanos }
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 145L, "pixel")
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 118L, "pixel")
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 155L, "pixel")
        hud.recordOpponentChargedMove("Lopunny", "Thunder Punch", 145L, "pixel")
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel")
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 180L, "other")
        assertEquals(listOf(118L, 155L), times())
        assertTrue(hud.activeOpponentMovePossibilities.value!!.chargedMoves.all { it.isConfirmed })
        hud.recordOpponentSpecies("Mimikyu", 778, emptyList(), listOf("Shadow Sneak" to PokemonType.GHOST))
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 119L, "pixel")
        assertEquals("Mimikyu", hud.activeOpponentMovePossibilities.value!!.speciesName)
        assertNull(times().single())
        hud.recordOpponentSpecies("Lopunny", 428, emptyList(), moves)
        assertEquals(listOf(119L, 155L), times())
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 190L, "pixel")
        assertEquals(listOf(190L, 155L), times())
        hud.beginEnergyForecast("next")
        hud.recordOpponentChargedMove("Lopunny", "Triple Axel", 191L, "pixel")
        hud.recordOpponentSpecies("Lopunny", 428, emptyList(), moves)
        assertTrue(hud.activeOpponentMovePossibilities.value!!.chargedMoves.none { it.isConfirmed })
    }

    @Test fun `two named charged moves remain confirmed across switches and remove other possibilities`() {
        val moves = listOf("Foul Play" to PokemonType.DARK, "Avalanche" to PokemonType.ICE, "Ice Punch" to PokemonType.ICE)
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), moves)
        DroidballOverlayPresentation.recordOpponentChargedMove("Sneasel", "Foul Play")
        DroidballOverlayPresentation.recordOpponentChargedMove("Sneasel", "FOUL PLAY")
        assertEquals(3, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.size)
        assertEquals(listOf("Foul Play"), DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.filter { it.isConfirmed }.map { it.name })

        DroidballOverlayPresentation.recordOpponentChargedMove("Sneasel", "Avalanche")
        DroidballOverlayPresentation.recordOpponentSpecies("Sealeo", 364, emptyList(), listOf("Body Slam" to PokemonType.NORMAL))
        assertEquals(false, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.single().isConfirmed)
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), moves)
        val confirmed = DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves
        assertEquals(listOf("Foul Play", "Avalanche"), confirmed.map { it.name })
        assertEquals(true, confirmed.all { it.isConfirmed })

        DroidballOverlayPresentation.reset()
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), moves)
        assertEquals(3, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.size)
        assertEquals(false, DroidballOverlayPresentation.activeOpponentMovePossibilities.value!!.chargedMoves.any { it.isConfirmed })
    }

    @Test fun `late move evidence cannot revive a fainted combatant`() {
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, listOf("Ice Shard" to PokemonType.ICE), listOf("Foul Play" to PokemonType.DARK))
        DroidballOverlayPresentation.markOpponentFainted("Sneasel")
        DroidballOverlayPresentation.recordOpponentChargedMove("Sneasel", "Foul Play")
        DroidballOverlayPresentation.setActivePlayerTypes(listOf(PokemonType.FIRE))
        assertNull(DroidballOverlayPresentation.activeOpponentMovePossibilities.value)
        assertEquals(true, DroidballOverlayPresentation.opponentSpecies.value.single().isFainted)
    }

    @Test fun `faint can precede sprite identity and zero survivors marks every known cell`() {
        DroidballOverlayPresentation.markOpponentFainted("Sneasel")
        DroidballOverlayPresentation.recordOpponentSpecies("Sneasel", 215, emptyList(), emptyList())
        assertEquals(true, DroidballOverlayPresentation.opponentSpecies.value.single().isFainted)
        DroidballOverlayPresentation.recordOpponentSpecies("Sealeo", 364, emptyList(), emptyList())
        DroidballOverlayPresentation.markOpponentTeamFainted()
        assertEquals(true, DroidballOverlayPresentation.opponentSpecies.value.all { it.isFainted })
        assertNull(DroidballOverlayPresentation.activeOpponentMovePossibilities.value)
    }
}
