package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayTerminalEmptyChargeTest {
    private val s = 1_000_000_000L
    private fun row(id: String, t: Long, payload: ArchivedTestimonyPayload, source: String = id,
        refs: List<String> = emptyList()) = ArchivedRealityArticle(id, "terminal", t, t, source, payload,
        refs, .99f, null, refs, t * 1_000_000)

    private fun bar(id: String, ms: Long, status: String, live: Int, orange: Int, appearance: Long = 2*s,
        uncertain: Int = 0) = row(id, ms, ArchivedCompleteHpBarObserved("OPPONENT", 240, 870,
        432, 887, 672, 1493, 188, live, orange, status, null, appearance, 240f, 98f,
        unmaskedUncertainColumns = uncertain), "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS")

    private fun sample() = MatchArchive(matchId = "terminal", articles = listOf(
        row("go", 1000, ArchivedMatchStarted),
        row("a", 2000, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Camerupt", 323), "PLAYER_SPECIES_OVERLAY_PIPELINE"),
        row("b", 2000, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Bastiodon", 411), "OPPONENT_SPECIES_OVERLAY_PIPELINE"),
        row("last", 3000, ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3), "OPPONENT_POKE_BALLS_WITNESS"),
        row("shields", 3200, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 1, 2), "OPPONENT_SHIELDS_WITNESS"),
        row("ready", 6000, ArchivedGetReadyWitnessed, "GET_READY_WITNESS"),
        row("banner", 10000, ArchivedRawText("Camerupt used Earth Power!"), "ANNOUNCEMENT_WITNESS"),
        row("use", 10000, ArchivedChargedMoveEnergySpent("PLAYER", "Camerupt", "Earth Power", 55,
            "ANNOUNCED_NAMED_CHARGED_MOVE_AND_REFERENCE_ENERGY_COST"), "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER", listOf("a","banner")),
        bar("orange", 11500, "DAMAGE_COLOR", 0, 72),
        bar("empty", 12100, "VISIBLE_EMPTY", 0, 0),
        row("result", 14900, ArchivedMatchEnded("WIN"), "BATTLE_INTERPRETER"),
    ))

    @Test fun noCryStillAllowsOneInferredFaintAndOneChargeCreditWithAnUpperBound() {
        val a = sample()
        val before = MatchArchiveSerializer.serialize(a)
        val reverse = a.copy(articles = a.articles.reversed())
        val verdict = requireNotNull(ReplayTerminalEmptyCharge.find(reverse))
        assertEquals(ReplayTerminalEmptyCharge.BASIS, verdict.basis)
        assertEquals("Bastiodon", verdict.owner.speciesName)
        assertEquals("empty", verdict.sourceArticleId)
        val model = MatchReplayModel(reverse)
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT }
        assertTrue(faint.label, faint.label.contains("inferred", true))
        val timing = faint.faintTiming as ReplayFaintTiming.Window
        assertEquals(12_100_000_000L, timing.by.atNanos)
        val credit = model.finishingAttributions.single()
        assertEquals("Earth Power", credit.moveName)
        assertEquals("Camerupt", credit.attackerSpeciesName)
        assertEquals(11_500_000_000L, credit.landingAtNanos)
        assertEquals(before, MatchArchiveSerializer.serialize(a))
    }

    @Test fun orangeAndResultOrTheWrongAppearanceNeverStandInForEmpty() {
        val a = sample()
        val without = a.copy(articles = a.articles.filterNot { it.articleId == "empty" })
        assertNull(ReplayTerminalEmptyCharge.find(without))
        for (other in listOf(
            bar("fake-empty", 12100, "UNRESOLVED_COLOR", 0, 0),
            bar("uncertain", 12100, "VISIBLE_EMPTY", 0, 0, uncertain = 1),
            bar("foreign", 12100, "VISIBLE_EMPTY", 0, 0, appearance = 3*s),
        )) assertNull(ReplayTerminalEmptyCharge.find(without.copy(articles = without.articles + other)))
    }

    @Test fun survivingSliverBlockCompetingAttackSwitchAndTimeoutVeto() {
        val a = sample()
        for (counter in listOf(
            bar("alive", 13000, "LIVE_COLOR", 1, 0),
            row("blocked", 11500, ArchivedRawText("BLOCKED!"), "OPPONENT_HP_EFFECTIVENESS_TEXT_WITNESS"),
            row("spent", 11800, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 0, 2), "OPPONENT_SHIELDS_WITNESS"),
            row("spent-before-banner", 9800, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 0, 2), "OPPONENT_SHIELDS_WITNESS"),
            row("uncatalogued-other-hit", 11900, ArchivedRawText("Camerupt used Rock Tomb!"), "ANNOUNCEMENT_WITNESS"),
            row("other-hit", 11900, ArchivedFastMoveUseObserved("new", "PLAYER", "OPPONENT", "a", "Camerupt",
                listOf("HP_DAMAGE_TICK"), "RECEIVED_DAMAGE"), "FAST_MOVE_USE_INTERPRETER"),
            row("return", 12600, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Forretress", 205), "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"),
            row("timeout", 13000, ArchivedRawText("Time’s up!"), "MATCH_OUTCOME_TEXT_WITNESS"),
            row("pending", 14900, ArchivedRawText("PENDING"), MatchEndAttackCredit.GATE_SOURCE),
        )) {
            val conflict = a.copy(articles = a.articles + counter)
            assertNull(counter.articleId, ReplayTerminalEmptyCharge.find(conflict))
            assertTrue(counter.articleId, MatchReplayModel(conflict).eventMarkers.none {
                it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Bastiodon")
            })
        }
    }

    @Test fun alternateRecordedHitBlockOrSurvivalWithdrawTheHypothesisToo() {
        val a = sample()
        val rows = a.articles.filterNot { it.articleId == "empty" } +
            bar("orange-confirmed", 11620, "SUSTAINED_DAMAGE_COLOR", 0, 72)
        assertEquals("Earth Power", ReplayTerminalEmptyCharge.likely(a.copy(articles = rows))?.move)
        assertNull(ReplayTerminalEmptyCharge.likely(a))
        for (contrary in listOf(
            bar("one-live-column", 11800, "LIVE_COLOR", 1, 0),
            row("blocked", 11800, ArchivedRawText("BLOCKED!"), "OPPONENT_HP_EFFECTIVENESS_TEXT_WITNESS"),
            row("another-use", 11800, ArchivedRawText("Camerupt used Rock Tomb!"), "ANNOUNCEMENT_WITNESS")
        )) assertNull(contrary.articleId, ReplayTerminalEmptyCharge.likely(a.copy(articles = rows + contrary)))
    }

    @Test fun unalteredBastiodonArchiveDoesNotClaimItRecordedAnEmptyBar() {
        val f = File("/mnt/overdex-backup/archives/2026-12-11-bastiodon-earth-power-holdout.8rCLEo/" +
            "2026-12-11_09-13-51_71395fa1-672b-40e5-a774-76b291e96c05.odxmatch.zip")
        assumeTrue(f.isFile)
        val original = f.inputStream().use { MatchArchivePackageReader.read(it) }
        val before = MatchArchiveSerializer.serialize(original)
        assertNull(ReplayTerminalEmptyCharge.find(original))
        val model = MatchReplayModel(original)
        val guess = requireNotNull(model.likelyTerminalFinisher)
        assertEquals("Earth Power", guess.move)
        assertEquals("Camerupt", guess.attacker)
        assertEquals("Bastiodon", guess.recipient)
        assertEquals("Earth Power", model.sceneAt(model.endNanos).likelyFinisher?.move)
        assertNull(model.sceneAt(guess.releaseAtNanos).likelyFinisher)
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            it.sourceAtNanos == guess.releaseAtNanos }
        assertTrue(marker.label.contains("likely finisher"))
        assertNull(marker.finishingAttribution)
        assertFalse(model.finishingAttributions.any { it.recipientSpeciesName == "Bastiodon" })
        assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Bastiodon") })
        // The prepared renderer preserves the unverified charge hypothesis (and never
        // promotes it to a faint or KO), including its exact evidence attachment.
        val beforeEnd = model.sceneAt(model.endNanos)
        val prepared = model.preparePlayback()
        val trapped = java.lang.Boolean.getBoolean("overdex.finishingTrap.active")
        if (trapped) {
            System.clearProperty("overdex.finishingTrap.attempt")
            System.setProperty("overdex.finishingTrap.armed", "true")
        }
        try {
            val fresh = MatchReplayModel(prepared)
            assertEquals(guess, fresh.likelyTerminalFinisher)
            assertEquals(model.eventMarkers, fresh.eventMarkers)
            assertEquals(beforeEnd, fresh.sceneAt(fresh.endNanos))
            assertNull(fresh.sceneAt(guess.releaseAtNanos).likelyFinisher)
            assertEquals(model.finishingAttributions, fresh.finishingAttributions)
        } finally {
            if (trapped) System.clearProperty("overdex.finishingTrap.armed")
        }
        if (trapped) assertNull(System.getProperty("overdex.finishingTrap.attempt"))
        assertEquals(before, MatchArchiveSerializer.serialize(original))
    }
}
