package com.example.overdex.battle.replay

import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedPlayerPokeBallCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.inference.TeamLossResolution
import com.example.overdex.battle.inference.VerifiedHpFaintResolution
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor

/** Completed-archive presentation intervals. No testimony or identity instant is changed. */
internal class ReplayKnockoutTrack(
    private val articles: List<ArchivedRealityArticle>,
    appearancesBySide: Map<String, List<ReplayIdentityObservation>>,
    reconciledLosses: Map<String, TeamLossResolution> = emptyMap(),
    verifiedHpLosses: Map<String, VerifiedHpFaintResolution> = emptyMap(),
    terminalLosses: Map<String, com.example.overdex.battle.inference.TerminalChargedFaintResolution> = emptyMap(),
    corroboratingHpLosses: Map<String, List<VerifiedHpFaintResolution>> = emptyMap(),
    private val limits: Map<String, com.example.overdex.battle.inference.TeamFaintLimits> = emptyMap(),
    terminalVisualIntervals: Map<String, ReplayFaintVisualInterval> = emptyMap(),
    reviewedCountHandoffs: Map<String, ReplayReviewedCountHandoff> = emptyMap(),
    simultaneousCries: Map<String, ReplayTimeBound> = emptyMap(),
    playerReturn: ReplayArchiveHpHandoff.PlayerReturn? = null,
) {
    // Conflicting duplicate IDs cannot supply a unique custody link.
    private val articlesById = articles.groupBy { it.articleId }.mapValues { (_, copies) -> copies.singleOrNull() }
    private val appearanceRunsBySide = appearancesBySide.mapValues { (_, appearances) ->
        buildList<ReplayIdentityObservation> {
            appearances.forEach { appearance ->
                val previous = lastOrNull()
                if (previous != null && key(previous.speciesName) == key(appearance.speciesName) &&
                    (previous.speciesId == null || appearance.speciesId == null || previous.speciesId == appearance.speciesId) &&
                    (previous.playerTeamSlot == null || appearance.playerTeamSlot == null ||
                        previous.playerTeamSlot == appearance.playerTeamSlot) &&
                    ('(' !in previous.speciesName || '(' !in appearance.speciesName ||
                        previous.speciesName.equals(appearance.speciesName, ignoreCase = true))) {
                    // Reading a more specific form does not replace the actor.
                    // Preserve its earliest appearance while keeping the form
                    // label and every source link available for the KO display.
                    this[lastIndex] = previous.copy(
                        speciesName = if (appearance.speciesName.length > previous.speciesName.length)
                            appearance.speciesName else previous.speciesName,
                        speciesId = previous.speciesId ?: appearance.speciesId,
                        playerTeamSlot = previous.playerTeamSlot ?: appearance.playerTeamSlot,
                        evidenceArticleIds = (previous.evidenceArticleIds + listOfNotNull(appearance.articleId) +
                            appearance.evidenceArticleIds).distinct(),
                    )
                } else add(appearance)
            }
        }
    }

    val knockouts: List<ReplayKnockout> = articles.mapNotNull { article ->
        val faint = article.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@mapNotNull null
        val name = faint.speciesName ?: return@mapNotNull null
        val at = article.monotonicTimeNanos ?: return@mapNotNull null
        val resolution = reconciledLosses[article.articleId]
        val hpResolution = verifiedHpLosses[article.articleId]
        val terminalResolution = terminalLosses[article.articleId]
        // Source-history resolvers compress an adjacent bare/form read.
        // Legacy identity reconstruction may already distinguish two configured
        // actors with the same Dex number, so retain its original intervals.
        val appearances = (if (resolution != null || hpResolution != null || terminalResolution != null) appearanceRunsBySide else appearancesBySide)[faint.side].orEmpty()
        if (hpResolution != null || terminalResolution != null) {
            val candidate = hpResolution?.owner ?: terminalResolution!!.owner
            val index = appearances.indexOfLast { it.atNanos <= candidate.appearanceAtNanos }
            val appearance = appearances.getOrNull(index) ?: return@mapNotNull null
            val replacement = appearances.getOrNull(index + 1)
            if (key(appearance.speciesName) != key(candidate.speciesName) ||
                replacement?.let { it.atNanos <= at } == true) return@mapNotNull null
            return@mapNotNull ReplayKnockout(faint.side, appearance.speciesName, appearance.atNanos,
                at, at, replacement?.atNanos, if (hpResolution != null) article.evidenceReferences.orEmpty() else terminalResolution!!.evidenceReferences,
                timing = hpResolution?.let { ReplayFaintTiming.ZeroHp(ReplayTimeBound(it.atNanos, it.emptyArticleId)) }
                    ?: ReplayTimeBound(at, terminalResolution!!.sourceArticleId).let { bound ->
                        if (DepartureCryFaint.isBasis(terminalResolution.basis)) ReplayFaintTiming.Cry(bound)
                        else ReplayFaintTiming.Window(null, bound)
                    },
                basis = if (hpResolution != null) VerifiedHpFaintResolver.BASIS else
                    terminalResolution!!.basis,
                visualInterval = terminalVisualIntervals[article.articleId]?.takeIf {
                    it.startedAtNanos >= appearance.atNanos && it.clearedAtNanos == at
                })
        }
        if (resolution != null) {
            val candidate = resolution.resolved ?: return@mapNotNull null
            // A source count can arrive after several entries. Its uniquely
            // resolved appearance, rather than the actor active at that count,
            // owns the KO and the presentation interval before its replacement.
            val index = appearances.indexOfLast { it.atNanos <= candidate.appearanceAtNanos }
            val appearance = appearances.getOrNull(index) ?: return@mapNotNull null
            if (key(appearance.speciesName) != key(candidate.speciesName)) return@mapNotNull null
            val replacement = appearances.getOrNull(index + 1)
            val reviewed = reviewedCountHandoffs[article.articleId]?.visual
            if (reviewed != null && (appearance.speciesId != reviewed.outgoing.speciesId ||
                    replacement == null || replacement.speciesId != reviewed.incoming.speciesId || replacement.atNanos != reviewed.badgeAtNanos))
                return@mapNotNull null
            val start = if (replacement == null || at < replacement.atNanos) at else
                maxOf(appearance.atNanos, replacement.atNanos - MIN_VISIBLE_KO_NANOS)
            val earlierHp = corroboratingHpLosses[faint.side].orEmpty().singleOrNull { hp ->
                hp.owner.appearanceAtNanos == candidate.appearanceAtNanos &&
                    key(hp.owner.speciesName) == key(candidate.speciesName) &&
                    hp.owner.speciesId == candidate.speciesId &&
                    hp.atNanos > appearance.atNanos && hp.atNanos < start
            }
            val countBefore = resolution.evidenceReferences.mapNotNull { articlesById[it]?.pokeBallCount(faint.side) }
                .filter { it.count == resolution.beforeCount && it.at < resolution.sourceAtNanos }
                .maxByOrNull { it.at }
            val countAfter = ReplayTimeBound(resolution.sourceAtNanos, resolution.lossId)
            val by = replacementBound(faint.side, replacement)?.takeIf { it.atNanos < countAfter.atNanos } ?: countAfter
            val after = countBefore?.let { ReplayTimeBound(it.at, it.articleId) }
            val cry = if (reviewed == null && earlierHp == null && replacement != null && countBefore != null &&
                at == resolution.sourceAtNanos && articlesById[resolution.lossId]?.pokeBallCount(faint.side)?.count == resolution.afterCount)
                ReplayCountDepartureTiming(articles, articlesById, resolution, countBefore.at, appearance, replacement,
                    appearanceRunsBySide[if (faint.side == "PLAYER") "OPPONENT" else "PLAYER"].orEmpty()).find()
            else null
            // An onset after the count may time artwork only. Keep the action cutoff,
            // resource transition and all KO evidence on their original clocks.
            val repeat = cry?.takeIf { it.closingChargeId == null }
            return@mapNotNull ReplayKnockout(
                closingCry = cry?.takeIf { it.closingChargeId != null },
                side = faint.side, speciesName = appearance.speciesName, appearanceAtNanos = appearance.atNanos,
                recordedAtNanos = reviewed?.faintSourceAtNanos ?: earlierHp?.atNanos ?: at,
                presentationAtNanos = reviewed?.faintSourceAtNanos ?: earlierHp?.atNanos ?: repeat?.timing?.onset?.atNanos ?: start,
                replacementAtNanos = replacement?.atNanos,
                sourceArticleIds = (resolution.evidenceReferences + listOfNotNull(replacement?.articleId) +
                    replacement?.evidenceArticleIds.orEmpty() + earlierHp?.evidenceReferences.orEmpty() +
                    repeat?.references.orEmpty()).distinct(),
                // An aggregate count proves a set of owners, not the count
                // after each earlier departure. In particular, do not move a
                // later count of one to the first faint or fabricate count two.
                verifiedPokeBallsAfter = resolution.afterCount.takeIf {
                    resolution.beforeCount - resolution.afterCount == 1
                },
                basis = if (earlierHp != null) "VERIFIED_HP_WITH_COUNT_CORROBORATION" else ReplayTeamLossProjection.BASIS,
                verifiedPokeBallsAtNanos = reviewed?.ballCountDropAtNanos ?: start,
                replacementHpArticleIds = resolution.replacementHpArticleIds,
                timing = reviewed?.let { ReplayFaintTiming.Cry(ReplayTimeBound(it.faintSourceAtNanos, article.articleId)) }
                    ?: earlierHp?.let { ReplayFaintTiming.ZeroHp(ReplayTimeBound(it.atNanos, it.emptyArticleId)) }
                    ?: repeat?.timing ?: ReplayFaintTiming.window(after, by),
            )
        }
        val current = appearances.indexOfLast { it.atNanos <= at }
        if (current < 0) return@mapNotNull null
        fun matches(index: Int) = index >= 0 && key(appearances[index].speciesName) == key(name)
        val beyondLateWindow = at - appearances[current].atNanos > LATE_FAINT_NANOS
        val resourceEvidence = if (matches(current - 1)) {
            citedResourceDrop(article, faint, appearances[current - 1], appearances[current].atNanos)
        } else null
        val index = when {
            // A delayed stable count can arrive several seconds after the new
            // species. Extend only this exact outgoing appearance's interval
            // when the faint cites its identity and the same-side count drop.
            matches(current - 1) && (!beyondLateWindow || resourceEvidence != null) -> current - 1
            matches(current) -> current
            else -> return@mapNotNull null
        }
        val appearance = appearances[index]
        val replacement = appearances.getOrNull(index + 1)
        val empty = playerReturn?.takeIf { it.lossId == article.articleId &&
            it.identity.articleId == replacement?.articleId && it.empty.atNanos >= appearance.atNanos }?.empty
        val start = empty?.atNanos ?: if (replacement == null || at < replacement.atNanos) at else
            maxOf(appearance.atNanos, replacement.atNanos - MIN_VISIBLE_KO_NANOS)
        val simultaneousCry = simultaneousCries[article.articleId]
        ReplayKnockout(
            side = faint.side, speciesName = name, appearanceAtNanos = appearance.atNanos,
            recordedAtNanos = at, presentationAtNanos = start,
            replacementAtNanos = replacement?.atNanos,
            sourceArticleIds = (listOf(article.articleId) + listOfNotNull(replacement?.articleId) +
                replacement?.evidenceArticleIds.orEmpty() + resourceEvidence?.articleIds.orEmpty() +
                article.evidenceReferences.orEmpty().takeIf { faint.basis == ReplayVideoReview.DEPARTURE_BASIS }.orEmpty()).distinct(),
            verifiedPokeBallsAfter = resourceEvidence?.remainingBalls,
            verifiedPokeBallsAtNanos = if (empty != null) at else start,
            // Let independent departure evidence supersede a match-end estimate.
            basis = faint.basis.takeIf { simultaneousCry != null || (article.sourceId == "MATCH_END_INTERPRETER" && it == MatchEndAttackCredit.BASIS) ||
                (article.sourceId == "REPLAY_VIDEO_REVIEW_DEPARTURE" && it == ReplayVideoReview.DEPARTURE_BASIS) },
            timing = empty?.let { ReplayFaintTiming.ZeroHp(it) }
                ?: simultaneousCry?.let { ReplayFaintTiming.Cry(it) }
                ?: ReplayFaintTiming.Window(null, replacementBound(faint.side, replacement)?.takeIf { it.atNanos < at }
                    ?: ReplayTimeBound(at, article.articleId)),
        )
    }.distinctBy { it.side to it.appearanceAtNanos }.let(::bounded)

    fun bounded(items: List<ReplayKnockout>): List<ReplayKnockout> =
        items.groupBy { it.side }.flatMap { (side, rows) ->
            limits[side]?.select(rows) { it.recordedAtNanos } ?: rows
        }.sortedBy { it.presentationAtNanos }

    /** A named actor alone cannot attach an arbitrarily delayed faint to a voluntary switch. */
    private fun citedResourceDrop(
        article: ArchivedRealityArticle,
        faint: ArchivedActivePokemonFaintedWitnessed,
        appearance: ReplayIdentityObservation,
        replacementAt: Long,
    ): ResourceDrop? {
        val at = article.monotonicTimeNanos ?: return null
        if (faint.basis !in setOf("${faint.side}_POKE_BALL_COUNT_DECREASE",
                "${faint.side}_POKE_BALL_COUNT_DECREASE_WITH_BATTLE_CRY")) return null
        val cited = (article.predecessorIds + article.evidenceReferences.orEmpty()).distinct()
            .mapNotNull { articlesById[it] }.filter { it.matchId == article.matchId }
        val identity = cited.singleOrNull { witness ->
            val species = witness.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@singleOrNull false
            val observedAt = witness.monotonicTimeNanos ?: return@singleOrNull false
            species.side == faint.side && key(species.speciesName) == key(appearance.speciesName) &&
                observedAt >= appearance.atNanos && observedAt < replacementAt
        } ?: return null
        val counts = cited.mapNotNull { it.pokeBallCount(faint.side) }.sortedBy { it.at }
        if (counts.size != 2) return null
        val (before, after) = counts
        // This path has a replacement, so a contradictory final 1 -> 0
        // reading cannot prove the outgoing actor's non-final knockout.
        if (before.at < appearance.atNanos || before.at >= replacementAt || after.at != at ||
            before.count - after.count != 1 || after.count < 1) return null
        // A stable unchanged count after entry proves a switch. Do not use a
        // later drop to retroactively turn that departure into a knockout.
        if (articles.any { witness ->
                witness.matchId == article.matchId && witness.pokeBallCount(faint.side)?.let {
                    it.at in replacementAt until after.at && it.count == before.count
                } == true
            }) return null
        return ResourceDrop(listOf(identity.articleId, before.articleId, after.articleId), after.count)
    }

    private data class ResourceDrop(val articleIds: List<String>, val remainingBalls: Int)

    /** A replacement bounds an already resolved outgoing loss at its own capture time. */
    private fun replacementBound(side: String, replacement: ReplayIdentityObservation?): ReplayTimeBound? {
        val article = replacement?.articleId?.let(articlesById::get) ?: return null
        val species = article.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        if (species.side != side || key(species.speciesName) != key(replacement.speciesName) ||
            article.monotonicTimeNanos != replacement.atNanos || article.confidence?.let { it in .80f..1f } != true) return null
        return ReplayTimeBound(replacement.atNanos, article.articleId)
    }

    private data class BallCount(val articleId: String, val at: Long, val count: Int)

    private fun ArchivedRealityArticle.pokeBallCount(side: String): BallCount? {
        val count = when (val value = payload) {
            is ArchivedPlayerPokeBallCountMeasured -> value.visibleCount.takeIf {
                side == "PLAYER" && value.maximumCount == 3
            }
            is ArchivedOpponentBattleResourceCountMeasured -> value.visibleCount.takeIf {
                side == "OPPONENT" && value.resource == "POKE_BALLS" && value.maximumCount == 3
            }
            else -> null
        } ?: return null
        return BallCount(articleId, monotonicTimeNanos ?: return null, count).takeIf { count in 0..3 }
    }

    fun at(side: String, cursor: Long, available: List<ReplayKnockout> = knockouts): ReplayKnockout? = available.lastOrNull {
        it.side == side && cursor >= it.presentationAtNanos &&
            (it.replacementAtNanos == null || cursor < it.replacementAtNanos)
    }

    // Supply the interval even before it begins so an earlier acoustic timing
    // does not render an unrelated default pose for this same appearance.
    fun visualIntervalAt(side: String, cursor: Long, appearanceAtNanos: Long,
        available: List<ReplayKnockout>): ReplayFaintVisualInterval? = available.singleOrNull {
        it.side == side && it.appearanceAtNanos == appearanceAtNanos &&
            it.visualInterval != null &&
            (it.replacementAtNanos == null || cursor < it.replacementAtNanos)
    }?.visualInterval

    companion object {
        private const val LATE_FAINT_NANOS = 2_000_000_000L
        const val MIN_VISIBLE_KO_NANOS = 650_000_000L
        private fun key(name: String) = TeamRosterSpeciesAttributor.speciesKey(name)
    }
}

internal data class ReplayKnockout(
    val side: String,
    val speciesName: String,
    val appearanceAtNanos: Long,
    val recordedAtNanos: Long,
    val presentationAtNanos: Long,
    val replacementAtNanos: Long?,
    val sourceArticleIds: List<String>,
    /** Completed-archive presentation only; the cited measurement retains its original clock. */
    val verifiedPokeBallsAfter: Int? = null,
    /** Separate the reconstructed conclusion from the archived faint witness. */
    val basis: String? = null,
    /** Earlier independent HP proof must not backdate a later resource count. */
    val verifiedPokeBallsAtNanos: Long = presentationAtNanos,
    val timing: ReplayFaintTiming = ReplayFaintTiming.Unknown,
    val replacementHpArticleIds: Set<String> = emptySet(),
    val visualInterval: ReplayFaintVisualInterval? = null,
    val closingCry: ReplayCountDepartureTiming.Match? = null,
) {
    // Leave a visible beat lying down before the next sprite replaces it.
    val finishByNanos: Long? get() = replacementAtNanos?.let {
        maxOf(presentationAtNanos + 1, it - minOf(100_000_000L, (it - presentationAtNanos) / 5))
    }
}
