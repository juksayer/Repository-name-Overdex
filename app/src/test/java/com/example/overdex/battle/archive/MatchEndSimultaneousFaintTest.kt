package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.CryDepartureEvidence
import com.example.overdex.battle.audio.LOCALIZED_CRY_CUE
import org.junit.Assert.*
import org.junit.Test

class MatchEndSimultaneousFaintTest {
    private val second = 1_000_000_000L
    private fun row(id: String, time: Int, source: String, payload: ArchivedTestimonyPayload, vararg refs: String) =
        ArchivedRealityArticle(id, "m", time.toLong(), time.toLong(), source, payload, refs.toList(), .95f,
            null, refs.toList(), time * second)
    private fun red(side: String) = ArchivedActiveHpBarMeasured(side, 10, 12, 112, 23, .01f, 400, 900, "RED")
    private fun cry(id: Int, mixed: Boolean) = ArchivedBattleCryLocalized(id, "a".repeat(64), .69f, second,
        if (mixed) "ending-overlapping-cries-v1" else "cry-waveform-v1")
    private val rows = listOf(
        row("start", 1, "BATTLE_INTERPRETER", ArchivedMatchStarted),
        row("p", 2, "PLAYER_SPECIES_WITNESS", ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Golbat", 42)),
        row("o", 2, "SPECIES_WITNESS", ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Vaporeon", 134)),
        row("p1", 3, "PLAYER_POKE_BALLS_WITNESS", ArchivedPlayerPokeBallCountMeasured(1, 3)),
        row("o1", 3, "OPPONENT_POKE_BALLS_WITNESS", ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)),
        row("hp", 7, "PLAYER_ACTIVE_HP_BAR_WITNESS", red("PLAYER")),
        row("ho", 7, "OPPONENT_ACTIVE_HP_BAR_WITNESS", red("OPPONENT")),
        row("clip", 7, "LOCALIZED_CRY_AUDIO_CAPTURE", ArchivedAudioCaptured("clip", "d".repeat(64), 64044,
            "audio/wav", 8000, 1, 4 * second, LOCALIZED_CRY_CUE, "PLAYBACK_POKEMON_GO")),
        row("cp", 8, CryDepartureEvidence.SOURCE, cry(42, false), "clip"),
        row("ocr", 10, "GOOD_EFFORT_WITNESS", ArchivedRawText("Good Effort!")),
        row("end", 10, "BATTLE_INTERPRETER", ArchivedMatchEnded("LOSS"), "ocr"),
        row("co", 8, CryDepartureEvidence.SOURCE, cry(134, true), "clip").copy(recordedAt = 13),
        row("gate", 10, MatchEndAttackCredit.GATE_SOURCE, ArchivedRawText("DRAINED"), "end").copy(recordedAt = 14),
    )
    private fun resolve(input: List<ArchivedRealityArticle>) =
        MatchEndAttackCredit.resolve(MatchArchive(matchId = "m", articles = input))
    private fun List<ArchivedRealityArticle>.change(id: String, transform: (ArchivedRealityArticle) -> ArchivedRealityArticle) =
        map { if (it.articleId == id) transform(it) else it }
    private fun noPair(label: String, input: List<ArchivedRealityArticle>) {
        val result = resolve(input)
        assertFalse(label, result.articles.any { it.payload == ArchivedMatchEnded("DRAW") })
        assertFalse(label, result.articles.any {
            (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis == MatchEndSimultaneousFaint.BASIS
        })
    }

    @Test fun distinctDeparturesCanResolveTheOutcomeWithoutInventingEitherAttack() {
        val zero = row("zero", 6, "PLAYER_POKE_BALLS_WITNESS", ArchivedPlayerPokeBallCountMeasured(0, 3))
        val duplicate = rows.single { it.articleId == "cp" }.copy(articleId = "another")
        for (order in listOf(rows, rows.reversed(), rows + zero + duplicate)) {
            val saved = resolve(order)
            assertEquals(1, saved.articles.count { it.payload == ArchivedMatchEnded("DRAW") })
            assertEquals(listOf(42, 134), saved.articles.mapNotNull {
                (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesId }.sorted())
            assertFalse(saved.articles.any { it.payload is ArchivedFinishingHitCredited })
            assertEquals(rows.single { it.articleId == "end" }, saved.supersededDecisions.single())
            assertEquals(saved, MatchEndAttackCredit.resolve(saved))
        }
    }

    @Test fun oneCryOrDuplicateOrUnrelatedSoundCannotOverturnAnOrdinaryLoss() {
        noPair("single", rows.filterNot { it.articleId == "co" })
        noPair("duplicate", rows.change("co") { it.copy(payload = cry(42, true)) })
        noPair("unrelated", rows.change("co") { it.copy(payload = cry(6, true)) })
        noPair("no overlap check", rows.change("co") { it.copy(payload = cry(134, false)) })
        noPair("different onset", rows.change("co") { it.copy(monotonicTimeNanos = 8 * second + 6_000_000) })
        noPair("unreferenced", rows.change("co") { it.copy(evidenceReferences = emptyList()) })
        noPair("no recording", rows.filterNot { it.articleId == "clip" })
        noPair("not drained", rows.change("gate") { it.copy(payload = ArchivedRawText("PENDING")) })
    }

    @Test fun survivalSwitchAndConcessionRemainDistinctFromDoubleKnockouts() {
        noPair("two left", rows.change("o1") { it.copy(payload = ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 2, 3)) })
        noPair("switch", rows + row("new", 9, "SPECIES_WITNESS", ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Mew", 151)))
        noPair("one column", rows + row("alive", 9, "PLAYER_ACTIVE_HP_BAR_WITNESS", red("PLAYER")))
        noPair("entrance", rows.change("o") { it.copy(monotonicTimeNanos = 8 * second - 20_000_000) })
        noPair("concession", rows + row("exit", 9, MatchEndConcession.SOURCE, ArchivedRawText("exit")))
        noPair("win", rows.change("end") { it.copy(payload = ArchivedMatchEnded("WIN")) })
        noPair("no screen", rows.filterNot { it.articleId == "ocr" })
    }
}
