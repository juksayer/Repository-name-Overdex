package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplaySimultaneousFinishTest {
    private val first = 10_000_000_000L
    private val second = first + 160_000L
    private val result = first + 3_000_000_000L
    private val basis = MatchEndSimultaneousFaint.BASIS

    private fun row(id: String, at: Long, payload: ArchivedTestimonyPayload, source: String = "witness",
                    refs: List<String> = emptyList()) =
        ArchivedRealityArticle(id, "match", at, at, source, payload, refs, null, null, refs, at)

    private val team = listOf(
        row("go", 1, ArchivedMatchStarted),
        row("player", 2, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Golbat", 42)),
        row("opponent", 3, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Vaporeon", 134)),
        row("p1", 4, ArchivedPlayerPokeBallCountMeasured(1, 3), "PLAYER_POKE_BALLS_WITNESS"),
        row("o1", 5, ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3), "OPPONENT_POKE_BALLS_WITNESS"),
        row("check", first - 2_000_000_000, ArchivedSpeciesCheckMeasured("PLAYER", 1, "OPENED",
            "HP_CONTRADICTION", first - 2_000_000_000, 0, 1_000_000_000)),
        row("c1", first, ArchivedBattleCryLocalized(42, "a", .96f, 900_000_000, "cry")),
        row("c2", second, ArchivedBattleCryLocalized(134, "b", .93f, 850_000_000, "cry")),
        row("result", result, ArchivedMatchEnded("DRAW"), "BATTLE_INTERPRETER"),
    )
    private val sources = listOf("result", "c1", "c2", "p1", "o1")
    private val faints = listOf(
        row("f1", first, ArchivedActivePokemonFaintedWitnessed("PLAYER", "Golbat", 42, basis),
            "MATCH_END_INTERPRETER", sources),
        row("f2", second, ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Vaporeon", 134, basis),
            "MATCH_END_INTERPRETER", sources),
    )
    private fun move(id: String, at: Long, hit: ArchivedFinishingHitCredited) = listOf(
        row(hit.moveArticleId, at, ArchivedDepartureFastMoveSoundMeasured(hit.moveName, "ref",
            hit.moveSourceAtNanos, emptyList()), "MATCH_END_AUDIO_REVIEW", listOf(hit.faintArticleId)),
        row(id, at, hit, "FINISHING_HIT_INTERPRETER", sources + hit.faintArticleId + hit.moveArticleId),
    )
    private val wing = move("wing", second, ArchivedFinishingHitCredited("f2", "PLAYER", "Golbat",
        "OPPONENT", "Vaporeon", "Wing Attack", "FAST", "a2", basis, first - 900_000_000, first, "c2"))
    private val water = move("water", first, ArchivedFinishingHitCredited("f1", "OPPONENT", "Vaporeon",
        "PLAYER", "Golbat", "Water Gun", "FAST", "a1", basis, first - 450_000_000, first, "c1"))

    private fun replay(rows: List<ArchivedRealityArticle>) =
        MatchReplayModel(MatchArchive(matchId = "match", articles = rows))

    @Test fun savedPairKeepsBothCryClocksAndLandsBothAttacksOnceEvenAfterSeeking() {
        val model = replay(team + faints + water + wing)
        val kos = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        assertEquals(listOf(first, second), kos.map { it.atNanos })
        assertEquals(listOf("c1", "c2"), kos.map { (it.faintTiming as ReplayFaintTiming.Cry).onset.articleId })
        assertEquals(listOf("Water Gun", "Wing Attack"), kos.map { it.finishingAttribution?.moveName })
        assertEquals(2, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE })
        assertEquals(2, model.finishingAttributions.size)
        assertTrue(model.finishingAttributions.all { it.landingAtNanos == first && it.reception == null })
        val contact = model.sceneAt(first).fastMoveActions
        assertEquals(2, contact.size)
        assertTrue(contact.all { it.progress == 1f && it.finishingAssociation?.basis == basis })
        assertEquals("DRAW", model.sceneAt(result).outcome)
        assertEquals(0, model.sceneAt(second).opponentResources.pokeBalls)
        assertEquals(0, model.sceneAt(second).playerResources.pokeBalls)
        assertEquals(1, model.sceneAt(first - 1).playerResources.pokeBalls)
        assertEquals(contact, model.sceneAt(first).fastMoveActions)
    }

    @Test fun drawAloneCreatesNoFaintsAndWithdrawnMoveCannotBeReinstatedByTheOtherCredit() {
        val draw = replay(team)
        assertTrue(draw.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
        assertTrue(draw.finishingAttributions.isEmpty())
        val decision = wing.last()
        val withdrawal = decision.copy(articleId = "withdrawal",
            payload = (decision.payload as ArchivedFinishingHitCredited).copy(valid = false))
        val revised = replay(team + faints + water + wing + withdrawal)
        assertEquals(2, revised.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT })
        assertEquals("Water Gun", revised.finishingAttributions.single().moveName)
    }
}
