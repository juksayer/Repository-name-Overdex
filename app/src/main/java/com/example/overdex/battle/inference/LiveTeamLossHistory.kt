package com.example.overdex.battle.inference

import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.RealityArticleArchiveMapper
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.RealityArticle

/** Small source-evidence projection; neither faint conclusions nor HUD state are inputs. */
internal class LiveTeamLossHistory(private val side: ActivePokemonSide,
    private val onRebuild: ((String, Int) -> Unit)? = null,
    private val cache: FaintHistoryCache? = null) {
    private val observations = linkedMapOf<String, TeamLossObservation>()
    private val conflictingIds = mutableSetOf<String>()
    private val conflictingObservations = mutableListOf<TeamLossObservation>()
    private val sources = mutableMapOf<String, RealityArticle>()
    private val benchEvidence = linkedSetOf<ArchivedRealityArticle>()
    private var benchSurvival = emptyList<TeamLossObservation.BenchAlive>()
    private val hpHistory = LiveVerifiedHpFaintHistory(side, onRebuild, cache)
    private val terminalHistory = LiveTerminalChargedFaintHistory(side, onRebuild, cache)
    private val limits = TeamFaintLimits(side == ActivePokemonSide.PLAYER)
    private var countsChanged = false
    var contradictedCountIds: Set<String> = emptySet()
        private set
    fun faintLimits(): TeamFaintLimits {
        if (countsChanged) {
            limits.updateCounts(observations.values.filterIsInstance<TeamLossObservation.Count>()
                .filterNot { it.articleId in contradictedCountIds },
                conflictingObservations.filterIsInstance<TeamLossObservation.Count>().map { it.atNanos }.toSet())
            countsChanged = false
        }
        return limits
    }

    private var attemptFrom = Long.MIN_VALUE
    var resolutions: List<TeamLossResolution> = emptyList()
        private set
    val hpReconciliation get() = hpHistory.reconciliation
    val terminalFaints get() = terminalHistory.resolutions
    fun terminalReturnProof(identityId: String) = terminalHistory.hasIndependentReturnProof(identityId)
    private val candidates get() = resolutions.flatMap { loss ->
        loss.resolvedCandidates.map { it to loss.sourceAtNanos }
    } + hpReconciliation.faints.map { it.owner to it.atNanos } + terminalFaints.map { it.owner to it.atNanos }

    val currentFaints get() = candidates.let { all ->
        if (all.isEmpty()) emptyList() else faintLimits().select(
            all.sortedBy { it.second }.distinctBy { TeamLossResolver.speciesKey(it.first.speciesName) }
        ) { it.second }
    }

    fun source(articleId: String): RealityArticle? = sources[articleId] ?: hpHistory.source(articleId) ?: terminalHistory.source(articleId)

    /** Look ahead on a confirmed decrease only; no early write to the official history. */
    fun previewSingleCount(article: RealityArticle): TeamLossResolution? {
        val count = article.confirmedFaintBallCount() ?: return null
        val at = article.monotonicTimeNanos ?: return null
        if (count.first != side || at < attemptFrom || article.id.value in conflictingIds) return null
        val counts = observations.values.filterIsInstance<TeamLossObservation.Count>()
            .filterNot { it.articleId in contradictedCountIds }
        val before = counts.filter { it.atNanos < at }.minOfOrNull { it.count } ?: return null
        if (before - count.second != 1 || counts.any { it.atNanos >= at }) return null
        return TeamLossResolver.resolve(observations.values.toList() + conflictingObservations + benchSurvival +
            TeamLossObservation.Count(article.id.value, at, count.second))
            .singleOrNull { it.lossId == article.id.value }
    }

    fun accept(article: RealityArticle): Boolean {
        val at = article.monotonicTimeNanos ?: return false
        if (at < attemptFrom) return false
        when (val reading = article.payload) {
            is PlayerPokeBallCountMeasured -> if (reading.visibleCount == 0) return false
            is OpponentBattleResourceCountMeasured -> if (reading.resource == OpponentBattleResource.POKE_BALLS && reading.visibleCount == 0) return false
            else -> Unit
        }
        val terminalChanged = terminalHistory.accept(article)
        val resultChanged = (article.payload as? MatchEnded)?.let { limits.result(it.result) } == true
        val hpChanged = hpHistory.accept(article) || terminalChanged || resultChanged
        if (article.payload == ObservationRestartedByUser || article.payload == ScreenIgnoredByUser) {
            countsChanged = true
            attemptFrom = at
            observations.clear(); conflictingIds.clear(); conflictingObservations.clear(); sources.clear()
            contradictedCountIds = emptySet()
            benchEvidence.clear()
            benchSurvival = emptyList()
            val changed = resolutions.isNotEmpty()
            resolutions = emptyList()
            return changed || hpChanged
        }
        val benchChanged = observeBenchEvidence(article)
        val id = article.id.value
        val observation = when (val p = article.payload) {
            is ActivePokemonSpeciesWitnessed -> if (p.side == side) {
                TeamLossObservation.Identity(id, at, p.speciesName, p.speciesId,
                    article.sourceId.id == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && p.ocrMatchBasis?.startsWith("EXACT") == true &&
                        article.confidence?.let { it in .80f..1f } == true)
            } else null
            is ActiveHpBarMeasured -> if (p.side == side) {
                val ordinary = side == ActivePokemonSide.OPPONENT &&
                    article.sourceId.id == "OPPONENT_ACTIVE_HP_BAR_WITNESS"
                val qualified = qualifiedHandoffBar(p.barLeft, p.barTop, p.barRight, p.barBottom,
                    p.sourceWidth, p.sourceHeight, article.confidence)
                val chargedRed = article.sourceId.id == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                    p.fillColor == "RED"
                val qualifiedFraction = p.filledFraction.takeIf {
                    qualified && (ordinary || chargedRed) && p.fillColor != "EMPTY" &&
                        p.barRight - p.barLeft >= (p.barBottom - p.barTop) * 6
                }
                when {
                    p.filledFraction > 0f && p.filledFraction <= 1f ->
                        TeamLossObservation.Alive(id, at,
                            ordinary && p.fillColor in setOf("GREEN", "YELLOW", "RED") &&
                                article.confidence?.let { it in .80f..1f } == true,
                            ordinary && qualified && p.fillColor != "EMPTY", qualifiedFraction, chargedRed)
                    side == ActivePokemonSide.OPPONENT && article.sourceId.id == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                        p.filledFraction == 0f && p.fillColor == "EMPTY" && qualified ->
                        TeamLossObservation.ChargedEmpty(id, at)
                    else -> null
                }
            } else null
            is BattleCryLocalized -> if (side == ActivePokemonSide.OPPONENT && qualifiedHandoffCry(
                    article.sourceId.id, p.speciesId, p.referenceSha256, p.durationNanos, p.correlation))
                TeamLossObservation.LocalizedCry(id, at, p.speciesId) else null
            is PlayerPokeBallCountMeasured -> if (side == ActivePokemonSide.PLAYER && p.maximumCount == 3) {
                TeamLossObservation.Count(id, at, p.visibleCount)
            } else null
            is OpponentBattleResourceCountMeasured -> if (side == ActivePokemonSide.OPPONENT &&
                p.resource == OpponentBattleResource.POKE_BALLS && p.maximumCount == 3) {
                TeamLossObservation.Count(id, at, p.visibleCount)
            } else null
            else -> null
        } ?: return if (benchChanged) reconcile() else hpChanged
        if (id in conflictingIds || observations[id] == observation) return if (benchChanged) reconcile() else hpChanged
        val wasCount = observations[id] is TeamLossObservation.Count
        if (observations.containsKey(id)) {
            conflictingIds += id
            conflictingObservations += requireNotNull(observations.remove(id))
            conflictingObservations += observation
            sources.remove(id)
        } else {
            observations[id] = observation
            sources[id] = article
            // Retain survival evidence for a future count, but HP alone cannot
            // create a team loss. Avoid rebuilding history every frame beforehand.
            if (observation is TeamLossObservation.Alive && resolutions.isEmpty()) return true
        }
        if (wasCount || observation is TeamLossObservation.Count) countsChanged = true
        return reconcile()
    }

    private fun observeBenchEvidence(article: RealityArticle): Boolean {
        if (side != ActivePokemonSide.PLAYER || article.matchId == null) return false
        when (article.payload) {
            is CropCaptured -> if (!PlayerBenchSurvivalEvidence.cropSource(article.sourceId.id)) return false
            is PlayerBenchHpMeasured, is PlayerTeamSlotConfigured, is PlayerTeamRosterConfirmation,
            MatchStarted, is MatchEnded, ObservationSessionStoppedByUser -> Unit
            else -> return false
        }
        val row = RealityArticleArchiveMapper.map(article)
        if (!benchEvidence.add(row)) return false
        if (article.payload is CropCaptured && benchEvidence.none { sample ->
                row.articleId in sample.evidenceReferences.orEmpty() || row.articleId in sample.predecessorIds
            }) return false
        val updated = PlayerBenchSurvivalEvidence.observations(benchEvidence.toList())
        if (updated == benchSurvival) return false
        benchSurvival = updated
        return true
    }

    private fun reconcile(): Boolean {
        val input = observations.values.toList() + conflictingObservations + benchSurvival
        val rejected = TeamLossResolver.contradictedCountIds(input)
        if (rejected != contradictedCountIds) {
            contradictedCountIds = rejected
            countsChanged = true
        }
        val compute = {
            onRebuild?.invoke("team_loss_${side.name}", input.size)
            TeamLossResolver.resolve(input, null, rejected)
        }
        resolutions = cache?.team(side, input, compute) ?: compute()
        return true
    }
}

/** A witness-confirmed native count; never a shield, stale screenshot, or guessed zero. */
internal fun RealityArticle.confirmedFaintBallCount(): Pair<ActivePokemonSide, Int>? {
    if (evidenceReferences.orEmpty().distinct().size < 2) return null
    val count = when (val p = payload) {
        is PlayerPokeBallCountMeasured -> (ActivePokemonSide.PLAYER to p.visibleCount).takeIf { p.maximumCount == 3 }
        is OpponentBattleResourceCountMeasured -> (ActivePokemonSide.OPPONENT to p.visibleCount)
            .takeIf { p.maximumCount == 3 && p.resource == OpponentBattleResource.POKE_BALLS }
        else -> null
    } ?: return null
    return count.takeIf { (side, value) -> value in 1..3 && sourceId.id == "${side.name}_POKE_BALLS_WITNESS" }
}
