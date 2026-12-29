package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class ReplayMissingTickFinishTest {
    private fun archive(name: String) = javaClass.getResourceAsStream("/replay/nov21-missing-tick-$name.json.gz")!!.use {
        MatchArchiveSerializer.deserialize(GZIPInputStream(it).bufferedReader().readText())
    }

    @Test fun twoDurationsPlusTwentyFiveMsAreInclusive() {
        for (duration in listOf(500_000_000L, 1_000_000_000L, 2_500_000_000L)) {
            val last = 101L
            assertTrue(ReplayMissingTickFinish.eligible(last, last + 2 * duration, duration))
            assertTrue(ReplayMissingTickFinish.eligible(last, last + 2 * duration + 16_000_000L, duration))
            assertTrue(ReplayMissingTickFinish.eligible(last, last + 2 * duration + 25_000_000L, duration))
            assertFalse(ReplayMissingTickFinish.eligible(last, last + 2 * duration + 25_000_001L, duration))
            assertFalse(ReplayMissingTickFinish.eligible(last, last - 1, duration))
            assertFalse(ReplayMissingTickFinish.strictlyEligible(last, last + 2 * duration + 1, duration))
        }
    }

    @Test fun golbatLandsOnceBeforeVaporeonsFaint() {
        val source = archive("wing")
        for (rows in listOf(source.articles, source.articles.reversed())) {
            val model = MatchReplayModel(source.copy(articles = rows))
            val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Vaporeon") }
            ReplayKoScore.check("Vaporeon Wing Attack", model, faint, "Vaporeon", "Golbat", "Wing Attack")
            val link = faint.finishingAttribution as ReplayFinishingFastAssociation
            assertEquals("Wing Attack", link.moveName)
            assertEquals("Golbat", link.attackerSpeciesName)
            assertEquals(84.289, (link.impactAtNanos - model.matchStartNanos!!) / 1e9, .001)
            assertEquals(85.255, (faint.atNanos - model.matchStartNanos!!) / 1e9, .001)
            assertNull(link.reception)
            assertTrue(faint.faintTiming is ReplayFaintTiming.Cry)
            assertEquals(1,model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.finishingAttribution == link })
            val landing = model.sceneAt(link.impactAtNanos)
            assertEquals(1,landing.fastMoveActions.count { it.finishingAssociation == link })
            assertFalse(landing.opponent!!.isFainted)
            assertTrue(model.sceneAt(faint.atNanos).opponent!!.isFainted)
            assertEquals(landing,model.sceneAt(link.impactAtNanos))
        }
    }

    @Test fun recordedAnchorControlsExpiryAndContradictions() {
        val source = archive("wing")
        val rows = source.articles
        val cry = rows.filter { (it.payload as? ArchivedBattleCryLocalized)?.speciesId == 134 }.maxBy { it.monotonicTimeNanos!! }
        val tick = rows.filter { (it.payload as? ArchivedActiveHpBarDamageTickMeasured)?.damagedSide == "OPPONENT" }.maxBy { it.monotonicTimeNanos!! }
        val limit = tick.monotonicTimeNanos!! + 2_000_000_000L + 25_000_000L
        fun credited(input: List<ArchivedRealityArticle>) = MatchReplayModel(source.copy(articles = input))
            .finishingFastMoveAssociations.any { it.recipientSpeciesName == "Vaporeon" }
        assertTrue(credited(rows - cry + cry.copy(monotonicTimeNanos = limit)))
        assertFalse(credited(rows - cry + cry.copy(monotonicTimeNanos = limit + 1)))
        assertFalse(credited(rows - cry))
        assertFalse(credited(rows + cry.copy(articleId = "gap", monotonicTimeNanos = limit,
            payload = ArchivedVisualCaptureGapObserved(1_000_000_000L))))
        val previousUse = rows.last { (it.payload as? ArchivedFastMoveUseObserved)?.attackingSide == "PLAYER" }
        assertFalse(credited(rows + previousUse.copy(articleId = "competing-attack",
            monotonicTimeNanos = tick.monotonicTimeNanos!! + 500_000_000L)))
        val live = rows.last { (it.payload as? ArchivedCompleteHpBarObserved)?.let { p ->
            p.side == "OPPONENT" && p.status == "LIVE_COLOR" } == true && it.monotonicTimeNanos!! <= cry.monotonicTimeNanos!! }
        val beforeCry = cry.monotonicTimeNanos!! - 100_000_000L
        assertFalse(credited(rows + live.copy(articleId = "survivor", monotonicTimeNanos = beforeCry,
            payload = (live.payload as ArchivedCompleteHpBarObserved).copy(liveColumns = 1))))
        assertFalse(credited(rows + cry.copy(articleId = "short-charge", monotonicTimeNanos = beforeCry,
            payload = ArchivedChargeMoveUsedAnnounced)))
    }

    @Test fun shortDischargeAndBlockedHitCannotBecomeAFastFinish() {
        val source = archive("discharge")
        val reads = source.articles.filter { it.payload is ArchivedRawText }
        val charge = reads.first { (it.payload as ArchivedRawText).value == "Galvantula used Discharge!" }.monotonicTimeNanos!!
        val warning = reads.filter { (it.payload as ArchivedRawText).value == "Attack incoming!" && it.monotonicTimeNanos!! <= charge }.maxOf { it.monotonicTimeNanos!! }
        assertEquals(6.834,(charge-warning)/1e9,.001)
        assertTrue(reads.any { (it.payload as ArchivedRawText).value == "BLOCKED!" && it.monotonicTimeNanos!! > charge })
        val replay = MatchReplayModel(source)
        val block = reads.first { it.monotonicTimeNanos!! >= charge && (it.payload as ArchivedRawText).value == "BLOCKED!" }
        assertTrue(replay.eventMarkers.any { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Discharge" in it.label })
        val blockedWindowFaints = replay.eventMarkers.filter {
            it.kind == ReplayEventMarkerKind.FAINT && it.atNanos in warning..block.monotonicTimeNanos!!
        }
        assertTrue(blockedWindowFaints.isEmpty())
        ReplayKoScore.check("blocked Discharge", replay, null, null, null, null)
        assertTrue(replay.finishingAttributions.none { it.landingAtNanos in warning..block.monotonicTimeNanos!! })
        assertTrue(replay.finishingFastMoveAssociations.none { it.basis == ReplayMissingTickFinish.BASIS })
    }
}
