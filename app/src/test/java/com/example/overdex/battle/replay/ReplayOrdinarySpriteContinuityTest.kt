package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplayOrdinarySpriteContinuityTest {
    private val second = 1_000_000_000L

    private fun row(at: Long, id: String, payload: ArchivedTestimonyPayload, source: String = id) =
        ArchivedRealityArticle(id, "ordinary", at * 1000, at * 1000, source, payload,
            emptyList(), 1f, null, emptyList(), at * second)

    private fun start() = listOf(
        row(1, "go", ArchivedMatchStarted),
        row(2, "player", ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Camerupt", 323), "PLAYER_SPECIES_OVERLAY_PIPELINE"),
        row(2, "opponent", ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Ninetales", 38), "OPPONENT_SPECIES_OVERLAY_PIPELINE"),
    )

    private fun check(side: String, reason: String = "HP_CONTRADICTION") =
        row(3, "check-$side", ArchivedSpeciesCheckMeasured(side, 1, "OPENED", reason, 3 * second, 0, second))

    private fun settled(side: String, appearance: Long? = 2 * second, live: Int = 100) =
        row(4, "hp-$side", ArchivedCompleteHpBarObserved(side, 10, 22, 210, 32, 672, 1493,
            189, live, 0, "LIVE_COLOR", null, appearance, 210f, 135f),
            "COMPLETE_${side}_HP_BAR_FRAME_WITNESS")

    private fun model(rows: List<ArchivedRealityArticle>) =
        MatchReplayModel(MatchArchive(matchId = "ordinary", articles = rows))

    private fun badge(at: Long, side: String, name: String, dex: Int) =
        row(at, "badge-$side-$at", ArchivedActivePokemonSpeciesWitnessed(side, name, dex,
            name, "EXACT_CATALOGUE_TEXT_EXPECTED_CASE"), "${side}_SPECIES_OVERLAY_PIPELINE")
            .copy(evidenceReferences = listOf("crop-$side-$at"))

    @Test fun `a lingering badge cannot put a fainted body back in a cleared slot`() {
        for (player in listOf(true, false)) for (withCrop in listOf(false, true)) {
            val side = if (player) "PLAYER" else "OPPONENT"
            val other = if (player) "OPPONENT" else "PLAYER"
            val (name, dex) = if (player) "Corviknight" to 823 else "Sableye" to 302
            val (next, nextDex) = if (player) "Oranguru" to 765 else "Gourgeist" to 711
            val rows = listOf(
                row(1, "go", ArchivedMatchStarted), badge(2, side, name, dex), badge(2, other, name, dex),
                row(3, "faint", ArchivedActivePokemonFaintedWitnessed(side, name, dex, "${side}_POKE_BALL_COUNT_DECREASE")),
                // The reader wakes later, but its vacancy started at the count drop.
                check(side, "BALL_DECREASE").copy(monotonicTimeNanos = 4 * second),
                badge(5, side, name, dex), badge(6, side, name, dex), badge(8, side, next, nextDex),
            )
            val recovered = if (withCrop) listOf(ReplayIdentityObservation(side, name, dex, 5 * second,
                "RECONSTRUCTED FROM ARCHIVED SPECIES CROP", ocrMatchBasis = "EXACT_CATALOGUE_TEXT_EXPECTED_CASE"))
            else emptyList()
            val replay = MatchReplayModel(MatchArchive(matchId = "ordinary", articles = rows),
                archivedCropIdentities = recovered)
            fun ReplayScene.actor() = if (player) playerArtworkCombatant else opponentArtworkCombatant
            assertEquals(name, replay.sceneAt(3 * second - 1).actor()?.speciesName)
            assertEquals(next, replay.sceneAt(8 * second).actor()?.speciesName)
            for (at in listOf(8 * second - 1, 5 * second, 3 * second, 6 * second)) {
                val scene = replay.sceneAt(at)
                assertNull("$side at $at", scene.actor())
                assertNull(if (player) scene.playerHp else scene.opponentHp)
                if (at >= 5 * second) {
                    val outgoing = if (player) scene.player else scene.opponent
                    assertEquals(3 * second, outgoing?.faintedAtNanos)
                    assertEquals(true, outgoing?.isFainted)
                }
                val mirror = if (player) scene.opponentArtworkCombatant else scene.playerArtworkCombatant
                assertEquals(name, mirror?.speciesName)
                assertEquals(false, mirror?.isFainted)
            }
            assertEquals(next, replay.sceneAt(8 * second).actor()?.speciesName)
            assertEquals(1, replay.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT })
        }
    }

    @Test fun `a check alone cannot erase a living fighter or prevent a switch and return`() {
        val replay = model(start() + listOf(check("PLAYER", "BALL_DECREASE"),
            badge(5, "PLAYER", "Camerupt", 323), badge(6, "PLAYER", "Oranguru", 765),
            badge(8, "PLAYER", "Camerupt", 323)))
        assertNull(replay.sceneAt(4 * second).playerArtworkCombatant)
        assertEquals("Camerupt", replay.sceneAt(5 * second).playerArtworkCombatant?.speciesName)
        assertEquals("Oranguru", replay.sceneAt(6 * second).playerArtworkCombatant?.speciesName)
        assertEquals("Camerupt", replay.sceneAt(8 * second).playerArtworkCombatant?.speciesName)
        assertTrue(replay.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
    }

    @Test fun `one accepted fighter on each side remains pictured during only an HP reread`() {
        val replay = model(start() + listOf(check("PLAYER"), check("OPPONENT"),
            row(9, "end", ArchivedMatchEnded("WIN"))))
        val at = replay.sceneAt(5 * second)
        assertEquals("Camerupt", at.heldPlayerSprite?.speciesName)
        assertEquals("Ninetales", at.heldOpponentSprite?.speciesName)
        assertNull(at.player)
        assertNull(at.opponent)
        assertNull(at.playerHp)
        assertNull(at.opponentHp)
        assertTrue(replay.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
        assertEquals("Camerupt", replay.sceneAt(7 * second).heldPlayerSprite?.speciesName)
        assertEquals("INFERRED VISUAL CONTINUITY", at.heldPlayerSprite?.identityBasis)
        assertNull(replay.sceneAt(9 * second).heldPlayerSprite)
        assertEquals(at.heldPlayerSprite, replay.sceneAt(5 * second).heldPlayerSprite)
    }

    @Test fun `ordinary attack by the same fighter can overcome a weak departure hint`() {
        val replay = model(start() + listOf(check("PLAYER", "DEPARTURE"),
            row(5, "ordinary-attack", ArchivedFastMoveUseObserved("use", "PLAYER", "OPPONENT",
                attackerSpeciesName = "Camerupt", evidenceKinds = listOf("HP_DAMAGE_TICK"), basis = "test")),
            row(9, "end", ArchivedMatchEnded("LOSS"))))
        assertNull(replay.sceneAt(4 * second).heldPlayerSprite)
        assertEquals("Camerupt", replay.sceneAt(7 * second).heldPlayerSprite?.speciesName)
        assertNull(replay.sceneAt(7 * second).player)
    }

    @Test fun `count loss departure and stopped play close the continuity bridge`() {
        val initial = start() + row(2, "balls-2", ArchivedPlayerPokeBallCountMeasured(2, 3), "PLAYER_POKE_BALLS_WITNESS")
        val end = row(9, "end", ArchivedMatchEnded("LOSS"))
        val variants = listOf(
            listOf(check("PLAYER", "DEPARTURE"), settled("PLAYER")),
            listOf(check("PLAYER"), settled("PLAYER"), row(4, "balls-1", ArchivedPlayerPokeBallCountMeasured(1, 3), "PLAYER_POKE_BALLS_WITNESS")),
            listOf(check("PLAYER"), settled("PLAYER"), row(4, "faint", ArchivedActivePokemonFaintedWitnessed("PLAYER", "Camerupt", 323, "COUNT"))),
            listOf(check("PLAYER"), settled("PLAYER"), row(4, "out", ArchivedOutOfBattleMenuWitnessed)),
            listOf(check("PLAYER"), row(4, "new", ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Gourgeist", 711),
                "PLAYER_SPECIES_OVERLAY_PIPELINE")),
        )
        for (rows in variants) assertNull(rows.map { it.articleId }.toString(),
            model(initial + rows + end).sceneAt(5 * second).heldPlayerSprite)
    }
}
