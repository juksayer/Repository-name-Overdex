package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.BattleCropContracts
import com.example.overdex.battle.observation.isSideLocatedSpeciesSource
import com.example.overdex.battle.inference.ConfirmedOpeningLead
import com.example.overdex.battle.inference.PlayerBenchSurvivalEvidence
import com.example.overdex.battle.inference.TeamLossObservation
import com.example.overdex.battle.inference.TeamLossResolution
import com.example.overdex.battle.inference.TeamLossResolver
import com.example.overdex.battle.inference.TerminalEffectFrame
import com.example.overdex.battle.inference.qualifiedCenteredDamage
import com.example.overdex.battle.inference.qualifiedHandoffBar
import com.example.overdex.battle.inference.qualifiedHandoffCry

/** Reconcile old count-derived conclusions without changing a single archived Article. */
internal class ReplayTeamLossProjection(archive: MatchArchive, reviewedHandoffs: List<ReplayReviewedCountHandoff> = emptyList()) {
    private val sourceArticles = archive.articles.filter { it.matchId == archive.matchId }
    private val uniqueSources = sourceArticles.groupBy { it.articleId }
        .mapNotNull { (id, copies) -> copies.distinct().singleOrNull()?.let { id to it } }.toMap()
    private val hpEvidence = ReplayHpEvidence(sourceArticles)
    private val playerIdentities = uniqueSources.values.filter { row ->
        val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed
        row.monotonicTimeNanos != null && p?.side == "PLAYER" && p.speciesId != null &&
            p.ocrMatchBasis?.startsWith("EXACT") == true && row.confidence?.let { it in .80f..1f } == true &&
            (row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || isSideLocatedSpeciesSource(row.sourceId))
    }.sortedBy { it.monotonicTimeNanos }
    private fun corroboratedPlayerCry(speciesId: Int, at: Long): Boolean {
        val owner = playerIdentities.lastOrNull { it.monotonicTimeNanos!! <= at } ?: return false
        val p = owner.payload as ArchivedActivePokemonSpeciesWitnessed
        // A very recent exact player entry can explain a cry between opponent
        // entry and badge. A stale player name can't exclude an opponent cue.
        return p.speciesId == speciesId && at - owner.monotonicTimeNanos!! <= 1_000_000_000L &&
            playerIdentities.none { it.monotonicTimeNanos == owner.monotonicTimeNanos && it.payload != p }
    }

    private val observationsBySide = listOf("PLAYER", "OPPONENT").associateWith { side ->
        // Keep contradictory copies here: the shared resolver needs them as
        // unknown barriers rather than silently bridging the missing evidence.
        val observations = sourceArticles.mapNotNull { article ->
            val at = article.monotonicTimeNanos ?: return@mapNotNull null
            when (val p = article.payload) {
                is ArchivedActivePokemonSpeciesWitnessed -> if (p.side == side)
                    TeamLossObservation.Identity(article.articleId, at, p.speciesName, p.speciesId,
                    article.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && p.ocrMatchBasis?.startsWith("EXACT") == true &&
                        article.confidence?.let { it in .80f..1f } == true) else null
                is ArchivedActiveHpBarMeasured -> if (p.side == side) {
                    val ordinary = side == "OPPONENT" && article.sourceId == "OPPONENT_ACTIVE_HP_BAR_WITNESS"
                    val qualified = qualifiedHandoffBar(p.barLeft, p.barTop, p.barRight, p.barBottom,
                        p.sourceWidth, p.sourceHeight, article.confidence)
                    val chargedRed = article.sourceId == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                        p.fillColor == "RED"
                    val qualifiedFraction = p.filledFraction.takeIf {
                        qualified && (ordinary || chargedRed) && p.fillColor != "EMPTY" &&
                            p.barRight - p.barLeft >= (p.barBottom - p.barTop) * 6
                    }
                    when {
                        hpEvidence.supportsSurvivalAtCapture(article) ->
                            TeamLossObservation.Alive(article.articleId, at,
                                ordinary && p.fillColor in setOf("GREEN", "YELLOW", "RED") &&
                                    article.confidence?.let { it in .80f..1f } == true,
                                ordinary && qualified && p.fillColor != "EMPTY", qualifiedFraction, chargedRed)
                        side == "OPPONENT" && article.sourceId == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                            p.filledFraction == 0f && p.fillColor == "EMPTY" && qualified ->
                            TeamLossObservation.ChargedEmpty(article.articleId, at)
                        else -> null
                    }
                } else null
                is ArchivedBattleCryLocalized -> if (side == "OPPONENT" && !corroboratedPlayerCry(p.speciesId, at) && qualifiedHandoffCry(
                        article.sourceId, p.speciesId, p.referenceSha256, p.durationNanos, p.correlation))
                    TeamLossObservation.LocalizedCry(article.articleId, at, p.speciesId) else null
                is ArchivedCompleteHpBarObserved -> when {
                    p.side == side && hpEvidence.corroboratedLiveProfile(article) ->
                        TeamLossObservation.Alive(article.articleId, at, liveProfile = true)
                    p.side == side && side == "OPPONENT" && article.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                        qualifiedCenteredDamage(p.barLeft, p.barTop, p.barRight, p.barBottom, p.sourceWidth, p.sourceHeight,
                            p.interiorColumns, p.liveColumns, p.damageColumns, p.status, article.confidence) ->
                        TeamLossObservation.CenteredDamage(article.articleId, at)
                    else -> null
                }
                is ArchivedPlayerPokeBallCountMeasured -> if (side == "PLAYER" && p.maximumCount == 3)
                    TeamLossObservation.Count(article.articleId, at, p.visibleCount) else null
                is ArchivedOpponentBattleResourceCountMeasured -> if (side == "OPPONENT" &&
                    p.resource == "POKE_BALLS" && p.maximumCount == 3)
                    TeamLossObservation.Count(article.articleId, at, p.visibleCount) else null
                else -> null
            }
        }
        if (side == "PLAYER") observations + PlayerBenchSurvivalEvidence.observations(sourceArticles) else observations
    }
    private val contradictedCountsBySide = observationsBySide.mapValues { (_, rows) ->
        TeamLossResolver.contradictedCountIds(rows)
    }
    val faintLimits = observationsBySide.mapValues { (side, rows) ->
        com.example.overdex.battle.inference.TeamFaintLimits(side == "PLAYER").also { limits ->
            val contradicted = contradictedCountsBySide.getValue(side)
            limits.updateCounts(rows.filterIsInstance<TeamLossObservation.Count>().filterNot { it.articleId in contradicted })
            uniqueSources.values.mapNotNull { (it.payload as? ArchivedMatchEnded)?.result }
                .mapNotNull { name -> com.example.overdex.model.BattleResult.entries.find { it.name == name } }
                .forEach(limits::result)
        }
    }
    private val reconciledSides = observationsBySide.filterValues { observations ->
        observations.filterIsInstance<TeamLossObservation.Count>().map { it.articleId }.distinct().size >= 2
    }.keys
    private val baselineResolutions = observationsBySide.mapValues { (side, observations) ->
        val opening = if (side == "PLAYER") confirmedOpeningLead(observations) else null
        TeamLossResolver.resolve(observations, opening, contradictedCountsBySide.getValue(side))
    }
    internal val playerCountResolutions: List<TeamLossResolution>
        get() = baselineResolutions.getValue("PLAYER")
    // Test the recording's earlier count against the ordinary owner resolver.
    // The actual count Article and its later native capture stay intact.
    private val reviewedResolutions = reviewedHandoffs.mapNotNull { handoff ->
        val visual = handoff.visual
        val baseline = baselineResolutions.getValue("OPPONENT").singleOrNull { it.lossId == handoff.afterCountArticleId }
            ?: return@mapNotNull null
        if (baseline.beforeCount != visual.ballCountBefore || baseline.afterCount != visual.ballCountAfter ||
            baseline.resolved?.speciesId?.let { it != visual.outgoing.speciesId } == true) return@mapNotNull null
        val observations = observationsBySide.getValue("OPPONENT").map { observation ->
            if (observation is TeamLossObservation.Count && observation.articleId == handoff.afterCountArticleId)
                observation.copy(atNanos = visual.ballCountDropAtNanos) else observation
        }
        val projected = TeamLossResolver.resolve(observations).singleOrNull { it.lossId == handoff.afterCountArticleId }
            ?.takeIf { it.resolved?.speciesId == visual.outgoing.speciesId } ?: return@mapNotNull null
        handoff to projected.copy(evidenceReferences = (projected.evidenceReferences + handoff.sourceArticleIds).distinct())
    }
    val acceptedHandoffs = reviewedResolutions.map { it.first }
    private val originalResolutions = baselineResolutions + ("OPPONENT" to baselineResolutions.getValue("OPPONENT").map { resolution ->
        reviewedResolutions.singleOrNull { (_, projected) -> projected.lossId == resolution.lossId }?.second ?: resolution
    })
    private val recoveredReturn = ReplayLastBallReturn.recover(archive, originalResolutions.getValue("OPPONENT"))
    val recoveredOpponentIdentity get() = recoveredReturn?.identity
    val resolutionsByArticleId: Map<String, TeamLossResolution> = buildMap {
        originalResolutions.forEach { (side, resolutions) ->
            resolutions.forEach { baseline ->
                val resolution = recoveredReturn?.resolution
                    ?.takeIf { side == "OPPONENT" && it.lossId == baseline.lossId } ?: baseline
                resolution.resolvedCandidates.forEach { candidate ->
                    // One captured 3 -> 1 count can resolve two owners without
                    // supplying either owner's individual faint clock. Keep
                    // their Articles distinct while both cite the same loss.
                    val id = "replay-team-loss:$side:${resolution.lossId}" +
                        if (resolution.beforeCount - resolution.afterCount == 1) "" else
                            ":${candidate.appearanceArticleId}"
                    put(id, resolution.copy(resolved = candidate))
                }
            }
        }
    }
    // A match-end inferred faint can share its source clock with the release
    // banner, even though the recipient is still alive during the windup.
    // Only a qualified same-exchange damage frame moves this survival check.
    val matchEndChargeDamageByFaintId: Map<String, ArchivedRealityArticle> =
        if (!MatchEndAttackCredit.ready(archive)) emptyMap() else sourceArticles
            .filter { it.sourceId == "FINISHING_HIT_INTERPRETER" && it.payload is ArchivedFinishingHitCredited }
            .associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }
            .mapNotNull { (id, credit) ->
                val faint = uniqueSources[id] ?: return@mapNotNull null
                val loss = faint.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@mapNotNull null
                val hit = credit.payload as ArchivedFinishingHitCredited
                val at = faint.monotonicTimeNanos ?: return@mapNotNull null
                val refs = credit.predecessorIds + credit.evidenceReferences.orEmpty()
                val charge = uniqueSources[hit.moveArticleId]
                val spend = charge?.payload as? ArchivedChargedMoveEnergySpent ?: return@mapNotNull null
                if (faint.sourceId != "MATCH_END_INTERPRETER" || loss.basis != MatchEndAttackCredit.BASIS ||
                    hit.basis != MatchEndAttackCredit.BASIS || !hit.valid || hit.moveKind != "CHARGED" ||
                    hit.cryArticleId != null || hit.landingAtNanos != at || hit.moveSourceAtNanos != at ||
                    charge.monotonicTimeNanos != at || id !in refs || charge.articleId !in refs ||
                    setOf(hit.attackingSide, hit.damagedSide) != setOf("PLAYER", "OPPONENT") ||
                    hit.damagedSide != loss.side || !hit.recipientSpeciesName.equals(loss.speciesName, true) ||
                    spend.side != hit.attackingSide || !spend.speciesName.equals(hit.attackerSpeciesName, true) ||
                    !spend.moveName.equals(hit.moveName, true)) return@mapNotNull null
                val ordered = sourceArticles.asSequence()
                    .filter { it.monotonicTimeNanos?.let { t -> t > at && t - at <= MATCH_END_DAMAGE_WINDOW } == true }
                    .sortedBy { it.monotonicTimeNanos }
                val damage = ordered.takeWhile { row ->
                    when (val p = row.payload) {
                        is ArchivedMatchEnded, ArchivedGetReadyWitnessed, ArchivedAttackIncoming,
                        ArchivedChargeMoveUsedAnnounced, is ArchivedChargedMoveEnergySpent, is ArchivedFastMoveUseObserved,
                        ArchivedObservationRestartedByUser, ArchivedObservationSessionStoppedByUser,
                        ArchivedScreenIgnoredByUser -> false
                        is ArchivedActivePokemonSpeciesWitnessed -> !p.speciesName.equals(
                            if (p.side == loss.side) loss.speciesName else hit.attackerSpeciesName, true)
                        is ArchivedRawText -> !(row.sourceId == "${loss.side}_HP_EFFECTIVENESS_TEXT_WITNESS" &&
                            p.value.trim().equals("BLOCKED!", true))
                        else -> true
                    }
                }.firstOrNull { row ->
                    val p = row.payload as? ArchivedCompleteHpBarObserved
                    p != null && p.side == loss.side && row.articleId in uniqueSources &&
                        row.sourceId == "COMPLETE_${loss.side}_HP_BAR_FRAME_WITNESS" &&
                        qualifiedCenteredDamage(p.barLeft, p.barTop, p.barRight, p.barBottom, p.sourceWidth,
                            p.sourceHeight, p.interiorColumns, p.liveColumns, p.damageColumns, p.status, row.confidence)
                } ?: return@mapNotNull null
                id to damage
            }.toMap()

    // A verified burst may support a saved final decision without a cry. Tie
    // the flash sequence to that recipient's damage frame and last-ball count;
    // do not treat an isolated flash as a departure or create another faint.
    val matchEndChargeEvidenceByFaintId: Map<String, List<String>> by lazy {
        matchEndChargeDamageByFaintId.mapValues { (id, damage) ->
            val faint = uniqueSources.getValue(id)
            val victim = faint.payload as ArchivedActivePokemonFaintedWitnessed
            val release = requireNotNull(faint.monotonicTimeNanos)
            val damageAt = requireNotNull(damage.monotonicTimeNanos)
            val bar = damage.payload as ArchivedCompleteHpBarObserved
            val refs = (faint.predecessorIds + faint.evidenceReferences.orEmpty()).distinct().mapNotNull(uniqueSources::get)
            val end = refs.singleOrNull { (it.payload as? ArchivedMatchEnded)?.result ==
                (if (victim.side == "OPPONENT") "WIN" else "LOSS") }?.monotonicTimeNanos
                ?: return@mapValues listOf(damage.articleId)
            fun count(row: ArchivedRealityArticle): Int? {
                if (row.sourceId != "${victim.side}_POKE_BALLS_WITNESS") return null
                return when (val p = row.payload) {
                    is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf { victim.side == "PLAYER" && p.maximumCount == 3 }
                    is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                        victim.side == "OPPONENT" && p.resource == "POKE_BALLS" && p.maximumCount == 3 }
                    else -> null
                }
            }
            val lastBall = refs.filter { count(it) == 1 && (it.monotonicTimeNanos ?: Long.MAX_VALUE) < release }
                .maxByOrNull { requireNotNull(it.monotonicTimeNanos) } ?: return@mapValues listOf(damage.articleId)
            if (sourceArticles.any { row ->
                    val t = row.monotonicTimeNanos ?: return@any false
                    (t in requireNotNull(lastBall.monotonicTimeNanos)..end && (count(row) ?: 0) > 1) ||
                        (t in (damageAt + 1)..end && when (val p = row.payload) {
                            is ArchivedGetReadyWitnessed, is ArchivedAttackIncoming, is ArchivedChargedMoveEnergySpent,
                            is ArchivedFastMoveUseObserved, is ArchivedObservationRestartedByUser,
                            is ArchivedObservationSessionStoppedByUser, is ArchivedScreenIgnoredByUser -> true
                            is ArchivedActivePokemonSpeciesWitnessed -> p.side == victim.side &&
                                (row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || p.speciesId != victim.speciesId)
                            is ArchivedRawText -> (row.sourceId == "${victim.side}_HP_EFFECTIVENESS_TEXT_WITNESS" &&
                                p.value.trim().equals("BLOCKED!", true)) ||
                                p.value.contains("surrender", true) || p.value.contains("conceded", true)
                            else -> false
                        })
                } || positivelyContradicted(faint, victim)) return@mapValues listOf(damage.articleId)
            val frames = sourceArticles.flatMap { row ->
                val p = row.payload as? ArchivedTerminalParticleObservations
                if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" || row.articleId !in uniqueSources ||
                    p?.requestedRecipient != victim.side || p.phaseAtNanos > release ||
                    release - p.phaseAtNanos > 12_000_000_000L) emptyList()
                else p.samples.filter { it.sourceAtNanos in damageAt..end && it.sourceAtNanos < p.sourceDeadlineNanos }
                    .map { TerminalEffectFrame(row.articleId, it) }
            }
            val burst = centeredDamageCollapseSequences(frames, damageAt, bar)
                .singleOrNull { end - it.clearedAt in 0..8_000_000_000L }
            listOf(damage.articleId) + burst?.evidenceReferences.orEmpty()
        }
    }

    val articles: List<ArchivedRealityArticle> = archive.articles.filterNot { article ->
        val faint = article.payload as? ArchivedActivePokemonFaintedWitnessed
        // A count can arrive after the outgoing bar emptied and before the new badge.
        // The save has already reconciled this gap using the sole survivor's later cry.
        // An unnamed HP reading in between cannot reassign it to the outgoing species.
        if (article.sourceId == "MATCH_END_INTERPRETER" && faint?.basis == MatchEndSimultaneousFaint.PRIOR_EMPTY_BAR &&
            archive.supersededDecisions.any { it.articleId == article.articleId && it.matchId == archive.matchId }) {
            return@filterNot resolutionsByArticleId.values.any { it.lossId in article.evidenceReferences.orEmpty() }
        }
        article.matchId == archive.matchId && faint != null && faint.side in reconciledSides &&
            ("POKE_BALL_COUNT" in faint.basis || faint.basis == BASIS || positivelyContradicted(article, faint))
    } + resolutionsByArticleId.mapNotNull { (id, resolution) ->
        val candidate = resolution.resolved ?: return@mapNotNull null
        val source = uniqueSources[resolution.lossId] ?: return@mapNotNull null
        val side = if (source.payload is ArchivedPlayerPokeBallCountMeasured) "PLAYER" else "OPPONENT"
        source.copy(
            articleId = id,
            sourceId = "REPLAY_TEAM_LOSS_PROJECTION",
            payload = ArchivedActivePokemonFaintedWitnessed(side, candidate.speciesName, candidate.speciesId, BASIS),
            predecessorIds = emptyList(),
            evidenceReferences = resolution.evidenceReferences,
            monotonicTimeNanos = acceptedHandoffs.singleOrNull { it.visual.faintArticleId == id }?.visual?.faintSourceAtNanos
                ?: resolution.sourceAtNanos,
        )
    }

    /** A full badge during countdown describes the starting team. The trainer's selected
     * lead and the first independent badge after GO must agree before naming its occupant. */
    private fun confirmedOpeningLead(observations: List<TeamLossObservation>): ConfirmedOpeningLead? {
        val go = uniqueSources.values.singleOrNull { it.payload is ArchivedMatchStarted } ?: return null
        val start = go.monotonicTimeNanos ?: return null
        val baseline = observations.filterIsInstance<TeamLossObservation.Count>()
            .filter { it.atNanos in start - OPENING_WINDOW_NANOS..start }.maxByOrNull { it.atNanos }
            ?.takeIf { it.count == 3 } ?: return null
        val firstAt = observations.filterIsInstance<TeamLossObservation.Identity>().minOfOrNull { it.atNanos }
            ?.takeIf { it in start..start + OPENING_WINDOW_NANOS } ?: return null
        // A forced replacement can bring the configured lead back even in the opening seconds.
        if (uniqueSources.values.any { row ->
                row.monotonicTimeNanos?.let { it in start..firstAt } == true && when (val p = row.payload) {
                    is ArchivedForcedReplacementPromptWitnessed -> true
                    is ArchivedActivePokemonFaintedWitnessed -> p.side == "PLAYER"
                    is ArchivedPlayerPokeBallCountMeasured -> p.maximumCount == 3 && p.visibleCount < 3
                    else -> false
                }
            }) return null
        val badge = uniqueSources.values.singleOrNull {
            val species = it.payload as? ArchivedActivePokemonSpeciesWitnessed
            species?.side == "PLAYER" && isSideLocatedSpeciesSource(it.sourceId) && it.monotonicTimeNanos == firstAt &&
                species.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") == true
        } ?: return null
        val species = badge.payload as ArchivedActivePokemonSpeciesWitnessed
        val crop = (badge.predecessorIds + badge.evidenceReferences.orEmpty()).distinct().mapNotNull(uniqueSources::get)
            .firstOrNull { (it.payload as? ArchivedCropCaptured)?.cropName == BattleCropContracts.playerActiveSpeciesText.cropName &&
                it.monotonicTimeNanos == firstAt } ?: return null
        val setup = ArchivedPlayerTeamConfiguration(sourceArticles)
        val lead = setup.recordsAt(start).singleOrNull { (it.payload as ArchivedPlayerTeamSlotConfigured).slot == 1 } ?: return null
        val selected = lead.payload as ArchivedPlayerTeamSlotConfigured
        val key = TeamLossResolver.speciesKey(selected.speciesName)
        if (TeamLossResolver.speciesKey(species.speciesName) != key ||
            species.speciesId != selected.speciesId ||
            setup.rosterSlotsAt(start)[1]?.let(TeamLossResolver::speciesKey) != key) return null
        return ConfirmedOpeningLead(baseline.articleId, badge.articleId,
            listOf(lead.articleId, go.articleId, badge.articleId, crop.articleId))
    }

    private fun positivelyContradicted(article: ArchivedRealityArticle, faint: ArchivedActivePokemonFaintedWitnessed): Boolean {
        val at = article.monotonicTimeNanos ?: return false
        val name = faint.speciesName ?: return false
        val observations = observationsBySide[faint.side].orEmpty()
        if (observations.groupBy { it.articleId }.values.any { it.distinct().size > 1 }) return false
        val identityObservations = observations.filterIsInstance<TeamLossObservation.Identity>()
        val namedIdentities = identityObservations.filter {
            it.speciesId != null && TeamLossResolver.speciesKey(it.speciesName).isNotBlank()
        }
        val contradictoryNames = namedIdentities.groupBy { TeamLossResolver.speciesKey(it.speciesName) }
            .filterValues { group -> group.map { it.speciesId }.distinct().size > 1 }.keys
        val contradictoryIds = namedIdentities.groupBy { it.speciesId }
            .filterValues { group -> group.map { TeamLossResolver.speciesKey(it.speciesName) }.distinct().size > 1 }.keys
        val identities = identityObservations.groupBy { it.atNanos }.toSortedMap()
        // An absent count drop is not a contradiction: a final count may have
        // disappeared before capture. Require independent later survival proof.
        val survivalAfter = matchEndChargeDamageByFaintId[article.articleId]?.monotonicTimeNanos ?: at
        return observations.filterIsInstance<TeamLossObservation.Alive>().any { alive ->
            val known = identities.entries.lastOrNull { it.key <= alive.atNanos }?.value.orEmpty()
            alive.atNanos > survivalAfter && known.mapNotNull { it.speciesId }.distinct().size <= 1 &&
                known.none { TeamLossResolver.speciesKey(it.speciesName) in contradictoryNames ||
                    it.speciesId in contradictoryIds } &&
                known.map { TeamLossResolver.speciesKey(it.speciesName) }.distinct().singleOrNull() ==
                TeamLossResolver.speciesKey(name)
        }
    }

    companion object {
        private const val MATCH_END_DAMAGE_WINDOW = 3_000_000_000L
        private const val OPENING_WINDOW_NANOS = 8_000_000_000L

        const val BASIS = "RECONCILED_TEAM_COUNT_LOSS"
    }
}
