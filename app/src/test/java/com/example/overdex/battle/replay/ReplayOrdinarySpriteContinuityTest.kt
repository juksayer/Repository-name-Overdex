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
