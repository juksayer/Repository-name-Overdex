package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.inference.*
import com.example.overdex.battle.observation.TeamFaintTracker
import com.example.overdex.battle.observation.ProcessingArchiveInput
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class RecordedDepartureCryTest {
    private fun archive(time: String) = javaClass.getResourceAsStream("/replay/nov23-$time.json.gz")!!.use {
        GZIPInputStream(it).bufferedReader().use { reader -> MatchArchiveSerializer.deserialize(reader.readText()) }
    }

    @Test fun weatherBallCreditsAbomasnowOnceAtJumpluffsCry() {
        val archive = archive("1732")
        val rows = archive.articles.mapNotNull { it.terminalFinishRecord() }
        val faint = DepartureCryFaint.resolve(rows).single()
        assertEquals(DepartureCryFaint.REPLACED, faint.basis)
        assertEquals("Jumpluff", faint.owner.speciesName)
        assertEquals(faint, DepartureCryFaint.resolve(rows.reversed()).single())
        val species = archive.articles.mapNotNull { it.payload as? ArchivedActivePokemonSpeciesWitnessed }
            .mapNotNull { p -> p.speciesId?.let { p.speciesName to it } }.toMap()
        val replay = MatchReplayModel(archive, species)
        val marker = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Jumpluff" in it.label }
        assertEquals(faint.atNanos, marker.atNanos)
        val credit = marker.finishingAttribution as? ReplayFinishingChargeAssociation
        assertNotNull(marker.label, credit)
        assertEquals("Abomasnow", credit!!.attackerSpeciesName)
        assertTrue(credit.moveName!!.startsWith("Weather Ball"))
        assertTrue(credit.landingAtNanos < marker.atNanos)
        assertEquals(credit.landingAtNanos, credit.reception?.atNanos)
    }

    @Test fun delayedCryWorksInLiveCustodyOrder() {
        val archive = archive("1732")
        val tracker = TeamFaintTracker(ActivePokemonSide.PLAYER)
        val hits = LiveFinishingHitResolver()
        val credits = mutableListOf<LiveFinishingHitDecision>()
        var published = 0
        for (a in archive.articles) {
            val payload = a.terminalFinishRecord()?.payload ?: when (val archived = a.payload) {
                is ArchivedRepeatCryDepartureCandidate -> RepeatCryDepartureCandidateObserved(archived.speciesId,
                    archived.side?.let(ActivePokemonSide::valueOf), archived.possibleAppearanceIds, archived.cryOccurrenceIds)
                is ArchivedPlayerShieldCountMeasured, is ArchivedFastMoveSoundMeasured, is ArchivedFastMoveIdentified,
                is ArchivedFastMoveRecipientVisualArtifactMeasured, is ArchivedActiveHpBarBorderPulseObserved,
                is ArchivedFastMoveUseObserved, is ArchivedAudioCaptured,
                is ArchivedDepartureFastMoveSoundMeasured, is ArchivedActiveHpBarDamageTickMeasured ->
                    ProcessingArchiveInput.restore(a)
                else -> continue
            }
            val article = RealityArticle(ArticleId(a.articleId), a.perceivedAt, a.recordedAt, SourceId(a.sourceId), payload,
                predecessorIds = a.predecessorIds.map(::ArticleId), confidence = a.confidence,
                matchId = MatchId(archive.matchId), monotonicTimeNanos = a.monotonicTimeNanos,
                evidenceReferences = a.evidenceReferences)
            credits += hits.accept(article)
            for (decision in tracker.acceptAll(article)) {
                if (decision.speciesName != "Jumpluff") continue
                published++
                credits += hits.accept(decision.sourceArticle.copy(id = ArticleId("derived-jumpluff"),
                    sourceId = SourceId("PLAYER_POKEMON_FAINT_WITNESS"),
                    payload = ActivePokemonFaintedWitnessed(ActivePokemonSide.PLAYER, decision.speciesName, 189, decision.basis),
                    evidenceReferences = decision.evidenceReferences))
            }
        }
        assertEquals(1, published)
        assertEquals("Abomasnow", credits.last().payload.attackerSpeciesName)
        assertTrue(credits.last().payload.valid)
    }

    // Use a copy of the recorded exchange to vary only the missing third-ball
    // read, cry, pending attack, shield use or visible survivor independently.
    @Test fun lastActiveNeedsNoResultReplacementOrFinalBallRead() {
        val rows = archive("1732").articles.mapNotNull { it.terminalFinishRecord() }
        val original = DepartureCryFaint.resolve(rows).single()
        val prefix = rows.filter { it.at <= original.atNanos }.map {
            if (it.payload is PlayerPokeBallCountMeasured && it.payload.visibleCount == 2)
                it.copy(payload = PlayerPokeBallCountMeasured(1, 3)) else it
        }
        val cry = prefix.single { it.id == original.sourceArticleId }
        val impact = prefix.single { it.id in original.evidenceReferences && it.payload is CompleteHpBarObserved &&
            DepartureCryFaint.orange(it.payload) }
        val owner = prefix.single { it.id == original.owner.appearanceArticleId }
        val resolved = DepartureCryFaint.resolve(prefix + cry.copy(id = "overlapping-window", at = cry.at + 5_000_000)).single()
        assertEquals(DepartureCryFaint.LAST, resolved.basis)
        assertEquals(cry.at, resolved.atNanos)
        assertTrue(resolved.evidenceReferences.contains(impact.id))
        val noCry = prefix - cry
        assertTrue(DepartureCryFaint.resolve(noCry + cry.copy(id = "only-result",
            payload = MatchEnded(com.example.overdex.model.BattleResult.LOSS))).isEmpty())
        val survivor = impact.copy(id = "tiny-survivor", at = impact.at + 1,
            payload = (impact.payload as CompleteHpBarObserved).copy(status = "LIVE_COLOR", liveColumns = 1))
        val mirror = owner.copy(id = "opposing-mirror", source = "OPPONENT_SPECIES_OVERLAY_PIPELINE",
            payload = (owner.payload as ActivePokemonSpeciesWitnessed).copy(side = ActivePokemonSide.OPPONENT))
        val entered = owner.copy(id = "new-entrance", source = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS", at = impact.at + 1)
        for (counter in listOf(survivor, mirror, entered)) assertTrue(DepartureCryFaint.resolve(prefix + counter).isEmpty())
        assertTrue(DepartureCryFaint.resolve(rows.filter { it.at <= cry.at }).isEmpty())
        val returned = owner.copy(id = "living-return", at = cry.at + 4_000_000_000L)
        assertTrue(DepartureCryFaint.resolve(rows + returned).isEmpty())
    }

    @Test fun competingAttackOrConfirmedBlockWithholdsCredit() {
        val archive = archive("1732")
        val species = mapOf("Gallade" to 475, "Abomasnow" to 460, "Jumpluff" to 189)
        val cast = archive.articles.last { (it.payload as? ArchivedChargedMoveEnergySpent)?.speciesName == "Abomasnow" }
        val at = cast.monotonicTimeNanos!! + 600_000_000
        val block = cast.copy(articleId = "blocked", sourceId = "ANNOUNCEMENT_WITNESS", monotonicTimeNanos = at,
            payload = ArchivedRawText("Blocked!"))
        val competing = block.copy(articleId = "another-attack", sourceId = "FAST_MOVE_USE_INTERPRETER",
            payload = ArchivedFastMoveUseObserved("second-hit", "OPPONENT", "PLAYER", attackerSpeciesName = "Abomasnow",
                evidenceKinds = listOf("HP_BORDER_PULSE"), basis = "TEST"))
        for (counter in listOf(block, competing)) {
            val model = MatchReplayModel(archive.copy(articles = archive.articles + counter), species)
            val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Jumpluff" in it.label }
            assertNull(marker.finishingAttribution)
        }
    }

    @Test fun lastOpponentCryWithoutOrangeReachesHudAndReplayOnce() {
        val match = archive("2037")
        val tracker = TeamFaintTracker()
        val terminalCry = match.articles.last { it.payload is ArchivedBattleCryLocalized }
        val at = requireNotNull(terminalCry.monotonicTimeNanos)
        val publishedOn = mutableListOf<String>()
        for (row in match.articles) {
            val payload = row.terminalFinishRecord()?.payload ?: continue
            val article = RealityArticle(ArticleId(row.articleId), row.perceivedAt, row.recordedAt, SourceId(row.sourceId),
                payload, matchId = MatchId(match.matchId), monotonicTimeNanos = row.monotonicTimeNanos,
                confidence = row.confidence, evidenceReferences = row.evidenceReferences)
            for (decision in tracker.acceptAll(article)) {
                if (decision.speciesName != "Vaporeon") continue
                publishedOn += row.articleId
                assertEquals(at, decision.sourceArticle.monotonicTimeNanos)
                assertTrue("HUD should already show the faint", "Vaporeon" in tracker.currentFaintNames())
            }
        }
        assertEquals(listOf(terminalCry.articleId), publishedOn)
        val replay = MatchReplayModel(match, mapOf("Golbat" to 42, "Vaporeon" to 134))
        val faint = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        assertEquals(at, faint.atNanos)
        assertTrue(replay.sceneAt(at).opponent!!.isFainted)
        assertFalse(replay.sceneAt(at - 1_000_000_000).opponent!!.isFainted)
        assertTrue(replay.sceneAt(at).opponent!!.isFainted)
    }

    @Test fun onlySecondShadowBallLandsWithVaporeonFaintCredit() {
        val match = archive("2037")
        val rows = (match.articles + archive("2037-banner-evidence").articles).sortedBy { it.sequenceNumber }
        fun replay(input: List<ArchivedRealityArticle>) = MatchReplayModel(match.copy(articles = input),
            mapOf("Golbat" to 42, "Vaporeon" to 134),
            chargedMovesBySpeciesName = mapOf("X(°o )X" to emptyList()))
        val model = replay(rows)
        val moves = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(2, moves.size)
        assertNull(moves.first().finishingAttribution)
        val firstHit = model.sceneAt(moves.first().atNanos)
        assertEquals("Vaporeon", firstHit.opponent?.speciesName)
        assertTrue(firstHit.chargedMoveActions.any { it.side == "PLAYER" && it.moveName == "Shadow Ball" &&
            it.phase == ReplayChargePhase.STRIKING && it.finishingAssociation == null })
        val faint = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
        val link = faint.finishingAttribution as? ReplayFinishingChargeAssociation
        assertNotNull(faint.label, link)
        assertEquals("Golbat", link!!.attackerSpeciesName)
        assertEquals("Shadow Ball", link.moveName)
        assertEquals(moves.last().finishingAttribution, link)
        assertEquals(83_041_637_914_872L, faint.atNanos)
        assertNull(link.reception)
        val landed = model.sceneAt(link.landingAtNanos)
        assertTrue(landed.chargedMoveActions.any { it.progress == 1f && it.finishingAssociation == link })
        assertFalse(model.sceneAt(moves.first().atNanos + 2_000_000_000L).opponent!!.isFainted)
        assertEquals(landed, model.sceneAt(link.landingAtNanos))
        val last = rows.single { it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == link.moveSourceAtNanos }
        val block = last.copy(articleId = "block", monotonicTimeNanos = link.moveSourceAtNanos + 1,
            payload = ArchivedRawText("Blocked!"))
        val trail = rows.single { it.articleId in link.impactSupportArticleIds }
        val survivor = trail.copy(articleId = "one-live-column", monotonicTimeNanos = trail.monotonicTimeNanos!! + 1,
            payload = (trail.payload as ArchivedCompleteHpBarObserved).copy(liveColumns = 1, damageColumns = 0))
        val competitor = last.copy(articleId = "competing-hit", sourceId = "FAST_MOVE_USE_INTERPRETER",
            monotonicTimeNanos = link.moveSourceAtNanos + 1,
            payload = ArchivedFastMoveUseObserved("other", "PLAYER", "OPPONENT", attackerSpeciesName = "Golbat",
                evidenceKinds = listOf("HP_BORDER_PULSE"), basis = "TEST"))
        val uncertainRead = survivor.copy(confidence = .25f)
        val withNoise = replay(rows + uncertainRead).finishingAttributions.single { it.recipientSpeciesName == "Vaporeon" }
        assertEquals(link.moveSourceAtNanos, withNoise.moveSourceAtNanos)
        assertEquals(link.faintSourceAtNanos, withNoise.faintSourceAtNanos)
        for (counter in listOf(block, survivor, competitor)) {
            assertFalse(counter.articleId, replay(rows + counter).finishingAttributions.any { it.recipientSpeciesName == "Vaporeon" })
        }
        assertFalse(replay(rows.filterNot { it.sourceId == "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW" })
            .eventMarkers.any { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label })
    }

    @Test fun lastOpponentRepeatCryRequiresIndependentEntrySideAndLastBall() {
        val rows = archive("2037").articles.mapNotNull { it.terminalFinishRecord() }
        val cry = rows.last { it.payload is BattleCryLocalized }
        val entry = rows.first { (it.payload as? BattleCryLocalized)?.speciesId == 134 }
        val slot = rows.first { it.payload is PlayerTeamSlotConfigured }
        val bar = rows.last { (it.payload as? CompleteHpBarObserved)?.side == ActivePokemonSide.OPPONENT }
        fun faints(input: List<TerminalFinishRecord>) = DepartureCryFaint.resolve(input)
            .filter { it.owner.speciesName == "Vaporeon" }
        val expected = faints(rows).single()
        assertEquals(cry.at, expected.atNanos)
        assertTrue(expected.evidenceReferences.containsAll(listOf(entry.id, cry.id)))
        // Attack attribution can improve independently. The faint needs no candidate move.
        val withoutAttacks = rows.filterNot { it.payload is FastMoveUseObserved || it.payload is ChargedMoveEnergySpent ||
            it.payload == ChargeMoveUsedAnnounced || it.source == "ANNOUNCEMENT_WITNESS" }
        assertEquals(expected, faints(withoutAttacks).single())
        assertEquals(listOf(expected), faints(rows.reversed() + cry.copy(id = "overlap", at = cry.at + 1)))
        val living = bar.copy(id = "surviving-column", at = cry.at + 1, payload =
            (bar.payload as CompleteHpBarObserved).copy(status = "LIVE_COLOR", liveColumns = 1))
        val mirror = slot.copy(payload = (slot.payload as PlayerTeamSlotConfigured).copy(speciesId = 134, speciesName = "Vaporeon"))
        val stillTwo = rows.map { r ->
            val p = r.payload as? OpponentBattleResourceCountMeasured
            if (p?.resource == OpponentBattleResource.POKE_BALLS && p.visibleCount == 1)
                r.copy(payload = p.copy(visibleCount = 2)) else r
        }
        val replacement = rows.last { (it.payload as? ActivePokemonSpeciesWitnessed)?.speciesName == "Sealeo" }
            .copy(id = "replacement", at = cry.at + 1)
        for (control in listOf(rows - entry, rows - cry, rows - slot, rows - slot + mirror, rows + living,
            rows + replacement, stillTwo, rows - cry + entry.copy(id = "same-audio", at = entry.at + 1))) {
            assertTrue(faints(control).isEmpty())
        }
    }

    @Test fun lowerScoreRequiresTheSeparatelyConfirmedLastOpponent() {
        val rows = archive("2037").articles.mapNotNull { it.terminalFinishRecord() }
        val cry = rows.last { it.payload is BattleCryLocalized }
        val sound = cry.payload as BattleCryLocalized
        val prefix = rows.filter { it.at <= cry.at } - cry
        fun last(input: List<TerminalFinishRecord>, score: Float) =
            DepartureCryFaint.resolve(input + cry.copy(payload = sound.copy(correlation = score)))
                .filter { it.owner.speciesName == "Vaporeon" }
        assertEquals(cry.at, last(prefix, .86f).single().atNanos)
        assertEquals(cry.at, last(prefix, .828f).single().atNanos)
        assertTrue(last(prefix, .499f).isEmpty())
        val entrance = prefix.first { (it.payload as? BattleCryLocalized)?.speciesId == sound.speciesId }
        assertTrue(last(prefix - entrance, .89f).isEmpty())
        val nonfinal = archive("1732").articles.mapNotNull { it.terminalFinishRecord() }
        val source = DepartureCryFaint.resolve(nonfinal).single().sourceArticleId
        val reduced = nonfinal.map { if (it.id == source)
            it.copy(payload = (it.payload as BattleCryLocalized).copy(correlation = .89f)) else it }
        assertTrue(DepartureCryFaint.resolve(reduced).isEmpty())
    }

    @Test fun lastCompleteTeamIsChosenOnTheSourceClockWithoutMixingSelections() {
        val rows = archive("2037").articles.mapNotNull { it.terminalFinishRecord() }
        val go = rows.single { it.payload == MatchStarted }.at
        val team = rows.filter { it.payload is PlayerTeamSlotConfigured }
        val lead = team.single { (it.payload as PlayerTeamSlotConfigured).slot == 1 }
        val mirror = (lead.payload as PlayerTeamSlotConfigured).copy(speciesName = "Vaporeon", speciesId = 134)
        val stale = team.map { it.copy(id = "old-" + it.id, at = it.at - 10,
            payload = if (it == lead) mirror else it.payload) }
        fun resolve(input: List<TerminalFinishRecord>) =
            DepartureCryFaint.resolve(input).filter { it.owner.speciesName == "Vaporeon" }
        val expected = resolve(rows).single()
        val later = lead.copy(id = "partial", at = go - 1)
        val postGo = stale.map { it.copy(id = "post-" + it.id, at = go + 1) }
        assertEquals(listOf(expected), resolve((rows + stale + later + postGo).reversed()))
        assertTrue(resolve(rows + later.copy(payload = mirror)).isEmpty())
        assertTrue(resolve((rows - lead) + stale).isEmpty())
        assertTrue(resolve(rows - team.toSet() + team.mapIndexed { idx, row -> row.copy(at = row.at + idx) }).isEmpty())
    }

    @Test fun blastoiseSurvivesLeafBlade() {
        val archive = archive("1734")
        assertFalse(DepartureCryFaint.resolve(archive.articles.mapNotNull { it.terminalFinishRecord() })
            .any { it.owner.speciesName == "Blastoise" })
        assertFalse(MatchReplayModel(archive).finishingAttributions.any { it.recipientSpeciesName == "Blastoise" })
    }
}
