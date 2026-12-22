package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedGetReadyWitnessed
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedPlayerPokeBallCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchEndSimultaneousFaint
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Two readable orange-trail frames tied to an already accepted pending receipt. */
@Serializable
data class ReplayPendingHpTrailReview(
    val useArticleId: String,
    val damageArticleId: String,
    val recipientSpecies: String,
    val firstOrangeVideoNanos: Long,
    val lastOrangeVideoNanos: Long,
) {
    internal fun hasSource(archive: MatchArchive): Boolean {
        if (recipientSpecies.isBlank() || firstOrangeVideoNanos !in 0 until lastOrangeVideoNanos ||
            lastOrangeVideoNanos > MAX_RECORDING_NANOS) return false
        val useRow = archive.articles.singleOrNull { it.matchId == archive.matchId && it.articleId == useArticleId }
            ?: return false
        val damageRow = archive.articles.singleOrNull { it.matchId == archive.matchId && it.articleId == damageArticleId }
            ?: return false
        val use = useRow.payload as? ArchivedFastMoveUseObserved ?: return false
        val tick = damageRow.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return false
        return use.attackingSide == "PLAYER" && use.damagedSide == "OPPONENT" &&
            tick.damagedSide == use.damagedSide && tick.afterFraction > 0f && tick.beforeFraction <= 1f &&
            tick.afterFraction < tick.beforeFraction && useRow.monotonicTimeNanos != null &&
            useRow.monotonicTimeNanos == damageRow.monotonicTimeNanos &&
            (damageArticleId in useRow.predecessorIds || damageArticleId in useRow.evidenceReferences.orEmpty())
    }

    private companion object {
        const val MAX_RECORDING_NANOS = 3_600_000_000_000L
    }
}

internal data class ReplayPendingHpTrail(val visibleThroughNanos: Long, val contradictedAtNanos: Long?)

/** Restores the display when separately witnessed ordinary HP disproves a persistent pending loss. */
internal object ReplayPendingHpRestoration {
    fun resolve(
        rows: List<ArchivedRealityArticle>,
        side: String,
        cycles: List<ReplayFastMoveCycle>,
        evidence: ReplayHpEvidence,
        sameRecipient: (Long, Long) -> Boolean,
        sameAttacker: (Long, Long) -> Boolean,
    ): Map<Long, Float> {
        if (side == "PLAYER") return playerAfterCharge(rows, evidence, sameRecipient, sameAttacker)
        if (side != "OPPONENT") return emptyMap()
        val reviewed = rows.filter { row ->
            val loss = row.payload as? ArchivedActivePokemonFaintedWitnessed
            row.sourceId == "MATCH_END_INTERPRETER" && row.monotonicTimeNanos != null &&
                loss?.side == "PLAYER" && loss.basis == MatchEndSimultaneousFaint.PRIOR_EMPTY_BAR
        }
        if (reviewed.isEmpty() && cycles.none { it.witness.side == "PLAYER" }) return emptyMap()
        val timed = rows.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val byId = timed.associateBy { it.articleId }
        val measured = reviewed.mapNotNull { loss ->
            restoredAfterEmptyBar(loss, timed, byId, evidence, sameRecipient, sameAttacker)
        }.toMap()
        if (cycles.none { it.witness.side == "PLAYER" }) return measured
        val bars = readProfiles(timed, side, evidence)
        return measured + cycles.filter { it.witness.side == "PLAYER" }.mapNotNull { cycle ->
            val receipt = cycle.witness.damageTicks.singleOrNull() ?: return@mapNotNull null
            val hit = receipt.observedAtNanos
            val support = cycle.witness.articleIds.mapNotNull(byId::get)
            val use = support.mapNotNull { it.payload as? ArchivedFastMoveUseObserved }.singleOrNull()
                ?.takeIf { it.attackingSide == "PLAYER" && it.damagedSide == side } ?: return@mapNotNull null
            val species = use.attackerSpeciesName ?: return@mapNotNull null
            val release = cycle.witness.windowEndNanos
            if (release <= hit || support.none { it.monotonicTimeNanos == release &&
                    it.payload is ArchivedChargeMoveUsedAnnounced }) return@mapNotNull null
            val limit = release + RETURN_SEARCH_NANOS
            val exchange = timed.filter { it.monotonicTimeNanos!! in (hit + 1)..limit }
            val faint = exchange.singleOrNull { row ->
                val lost = row.payload as? ArchivedActivePokemonFaintedWitnessed
                row.sourceId == "PLAYER_POKEMON_FAINT_WITNESS" && lost?.side == "PLAYER" &&
                    lost.speciesName.equals(species, true) && lost.basis == "PLAYER_POKE_BALL_COUNT_DECREASE" &&
                    row.monotonicTimeNanos!! > release && countConfirmsFaint(row, timed, byId)
            } ?: return@mapNotNull null
            val faintAt = requireNotNull(faint.monotonicTimeNanos)
            if (!sameAttacker(hit, faintAt - 1)) return@mapNotNull null
            val preHit = bars.lastOrNull { it.at in cycle.startedAtNanos until hit &&
                it.profile.damageColumns == 0 && it.matches(receipt.before) } ?: return@mapNotNull null
            val atHit = bars.singleOrNull { it.at == hit && it.profile.damageColumns > 0 &&
                it.matches(receipt.after) } ?: return@mapNotNull null
            if (preHit.fraction <= atHit.fraction || !atHit.damageEndsNear(receipt.before)) return@mapNotNull null
            val normalBars = bars.filter { it.at in maxOf(release, faintAt - RESTORED_BAR_FAINTER_LEAD_NANOS)..limit &&
                it.profile.damageColumns == 0 && ReplaySliverExchange.inBattlePosition(it.profile) }
            val first = normalBars.firstOrNull() ?: return@mapNotNull null
            val repeat = normalBars.getOrNull(1) ?: return@mapNotNull null
            if (!first.matches(receipt.before) || !repeat.matches(first.fraction) ||
                !sameRecipient(preHit.at, repeat.at) ||
                exchange.any { row -> row.monotonicTimeNanos!! <= repeat.at && intervenes(row, release, faintAt, side) }
            ) return@mapNotNull null
            first.at to first.fraction
        }.groupBy({ it.first }, { it.second }).mapNotNull { (at, values) ->
            values.singleOrNull()?.let { at to it }
        }.toMap()
    }

    /**
     * A charge can interrupt pending damage before a Fast Move use or receipt is established.
     * The reviewed count loss cites the outgoing empty rail, which can precede the count by
     * several frames. Use that boundary for the return. This changes only the HP baseline.
     */
    private fun restoredAfterEmptyBar(
        loss: ArchivedRealityArticle,
        timed: List<ArchivedRealityArticle>,
        byId: Map<String, ArchivedRealityArticle>,
        evidence: ReplayHpEvidence,
        sameRecipient: (Long, Long) -> Boolean,
        sameAttacker: (Long, Long) -> Boolean,
    ): Pair<Long, Float>? {
        if (!countConfirmsFaint(loss, timed, byId)) return null
        val lostAt = requireNotNull(loss.monotonicTimeNanos)
        val emptyAt = loss.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull { row ->
            val hp = row.payload as? ArchivedCompleteHpBarObserved
            row.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" && row.confidence?.let { it in .8f..1f } == true &&
                hp != null && ReplaySliverExchange.whole(hp, "PLAYER") && hp.status == "VISIBLE_EMPTY" &&
                hp.liveColumns == 0 && hp.damageColumns == 0
        }?.monotonicTimeNanos ?: return null
        val release = timed.singleOrNull { row ->
            val move = row.payload as? ArchivedChargedMoveEnergySpent
            row.monotonicTimeNanos!! in (lostAt - RETURN_SEARCH_NANOS) until emptyAt &&
                row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" && move?.side == "OPPONENT" &&
                move.speciesName.isNotBlank() && move.moveName.isNotBlank()
        }?.monotonicTimeNanos ?: return null
        val exchange = timed.filter { it.monotonicTimeNanos!! in (release - MAX_PENDING_TRAIL_NANOS)..lostAt }
        val bars = readProfiles(exchange, "OPPONENT", evidence, allowUncertainRemainder = true)
        val prior = bars.filter { it.at < release }
        val pending = prior.takeLastWhile { it.profile.damageColumns > 0 }
        val before = prior.getOrNull(prior.size - pending.size - 1) ?: return null
        val returned = bars.filter { it.at > emptyAt }
        if (pending.size < 2 || returned.size < 2 ||
            pending.first().at - before.at > MAX_TRAIL_PROFILE_GAP_NANOS ||
            !exchange.any { it.monotonicTimeNanos!! in before.at until release && isReplayAttackIncomingCue(it) } ||
            !sameAttacker(before.at, emptyAt - 1) || !sameRecipient(before.at, returned.last().at)) return null
        val appearance = before.profile.appearanceStartedAtNanos ?: return null
        val low = pending.first()
        val baseline = before.profile.liveColumns.toFloat() / before.profile.interiorColumns
        if (low.profile.damageColumns <= 2 * BAR_COLUMN_TOLERANCE ||
            pending.any { !it.matches(low.fraction) || !it.damageEndsNear(baseline) } ||
            returned.any { !ReplaySliverExchange.inBattlePosition(it.profile) || it.profile.damageColumns != 0 ||
                !it.matches(before.fraction) || !it.matches(returned.first().fraction) } ||
            returned.zipWithNext().any { (a, b) -> b.at - a.at > MAX_TRAIL_PROFILE_GAP_NANOS }) return null

        // Bright background can obscure the empty tail. Require a clean anchor for
        // each level in addition to a matching independent fill on every frame.
        if (!before.clear() || pending.none { it.clear() } || returned.none { it.clear() }) return null
        val acceptedFrames = (pending + returned).mapTo(hashSetOf()) { it.at }
        if (exchange.any { row ->
                val at = requireNotNull(row.monotonicTimeNanos)
                if (at <= before.at) return@any false
                when (val p = row.payload) {
                    is ArchivedCompleteHpBarObserved -> p.side == "OPPONENT" &&
                        (at !in acceptedFrames || p.appearanceStartedAtNanos != appearance)
                    is ArchivedActiveHpBarDamageTickMeasured, is ArchivedFastMoveUseObserved -> true
                    is ArchivedChargedMoveEnergySpent -> at != release
                    is ArchivedAttackIncoming, is ArchivedChargeMoveUsedAnnounced -> at > release
                    else -> intervenes(row, release, lostAt, "OPPONENT")
                }
            }) return null
        return returned.first().let { it.at to it.fraction }
    }

    /**
     * The replacement's HP may dip just before its own charge. Keep those samples at
     * capture time, but don't carry that uncredited loss past two returning outlines
     * which agree with the last settled tick. Neither a move nor a tick is generated.
     */
    private fun playerAfterCharge(
        rows: List<ArchivedRealityArticle>,
        evidence: ReplayHpEvidence,
        samePlayer: (Long, Long) -> Boolean,
        sameOpponent: (Long, Long) -> Boolean,
    ): Map<Long, Float> {
        val handoff = rows.singleOrNull { row ->
            val loss = row.payload as? ArchivedActivePokemonFaintedWitnessed
            row.sourceId == "MATCH_END_INTERPRETER" && loss?.side == "PLAYER" &&
                loss.basis == MatchEndSimultaneousFaint.PRIOR_EMPTY_BAR
        }?.monotonicTimeNanos ?: return emptyMap()
        val after = rows.filter { it.monotonicTimeNanos?.let { t -> t > handoff } == true }
            .sortedBy { it.monotonicTimeNanos }
        val ready = after.firstOrNull { it.payload == ArchivedGetReadyWitnessed }?.monotonicTimeNanos ?: return emptyMap()
        val release = after.firstOrNull { it.monotonicTimeNanos!! in ready..(ready + MAX_PENDING_TRAIL_NANOS) &&
            it.payload is ArchivedChargedMoveEnergySpent }?.takeIf {
            it.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" && (it.payload as ArchivedChargedMoveEnergySpent).side == "PLAYER"
        }?.monotonicTimeNanos ?: return emptyMap()
        val faint = after.firstOrNull { row ->
            val p = row.payload as? ArchivedActivePokemonFaintedWitnessed
            row.monotonicTimeNanos!! in release..(release + RETURN_SEARCH_NANOS) && p?.side == "OPPONENT" &&
                row.sourceId == "OPPONENT_POKEMON_FAINT_WITNESS" && p.basis == "OPPONENT_POKE_BALL_COUNT_DECREASE"
        }?.monotonicTimeNanos ?: return emptyMap()
        val last = after.lastOrNull { row ->
            row.monotonicTimeNanos!! < ready && (row.payload as? ArchivedActiveHpBarDamageTickMeasured)?.damagedSide == "PLAYER" &&
                evidence.acceptsSingleHit(row)
        } ?: return emptyMap()
        val hit = requireNotNull(last.monotonicTimeNanos)
        val settled = (last.payload as ArchivedActiveHpBarDamageTickMeasured).afterFraction
        val exchange = after.filter { it.monotonicTimeNanos!! in (hit + 1)..(release + RETURN_SEARCH_NANOS) }
        val profiles = readProfiles(exchange.filter { it.monotonicTimeNanos!! > faint }, "PLAYER", evidence,
            allowUncertainRemainder = true).take(2)
        if (profiles.size != 2 || !profiles.first().matches(profiles.last().fraction) ||
            profiles.last().at - profiles.first().at > 2 * MAX_TRAIL_PROFILE_GAP_NANOS || profiles.any { it.profile.damageColumns != 0 || !it.matches(settled) ||
                !ReplaySliverExchange.inBattlePosition(it.profile) || !it.clear() } ||
            !samePlayer(hit, profiles.last().at) || !sameOpponent(hit, faint - 1)) return emptyMap()
        if (exchange.any { row ->
                val at = row.monotonicTimeNanos!!
                at <= profiles.last().at && when (val p = row.payload) {
                    is ArchivedActiveHpBarDamageTickMeasured -> p.damagedSide == "PLAYER"
                    is ArchivedFastMoveUseObserved -> p.damagedSide == "PLAYER"
                    is ArchivedCompleteHpBarObserved -> p.side == "PLAYER" && profiles.none { it.at == at }
                    is ArchivedActiveHpBarMeasured -> p.side == "PLAYER" && at > ready &&
                        !profiles.first().matches(p.filledFraction)
                    is ArchivedActivePokemonFaintedWitnessed -> at != faint
                    is ArchivedChargedMoveEnergySpent -> at != release
                    ArchivedGetReadyWitnessed -> at != ready
                    else -> intervenes(row, release, faint, "PLAYER")
                }
            }) return emptyMap()
        val before = exchange.filter { it.monotonicTimeNanos!! < ready && it.sourceId == "PLAYER_ACTIVE_HP_BAR_WITNESS" &&
            (it.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER" && evidence.supportsSurvivalAtCapture(it) }
        val drop = before.lastOrNull() ?: return emptyMap()
        if (ready - drop.monotonicTimeNanos!! > MAX_TRAIL_PROFILE_GAP_NANOS ||
            before.none { profiles.first().matches((it.payload as ArchivedActiveHpBarMeasured).filledFraction) } ||
            (settled - (drop.payload as ArchivedActiveHpBarMeasured).filledFraction) * profiles.first().profile.interiorColumns <=
                2 * BAR_COLUMN_TOLERANCE) return emptyMap()
        return mapOf(profiles.first().at to profiles.first().fraction)
    }

    fun trails(
        rows: List<ArchivedRealityArticle>,
        side: String,
        cycles: List<ReplayFastMoveCycle>,
        evidence: ReplayHpEvidence,
        sameRecipient: (Long, Long) -> Boolean,
        trailReviews: List<ReplayPendingHpTrailReview>,
        reviewToSource: (Long) -> Long?,
        recipientMatches: (String, Long) -> Boolean,
    ): Map<Long, ReplayPendingHpTrail> {
        if (side != "OPPONENT" || cycles.none { it.witness.side == "PLAYER" }) return emptyMap()
        val timed = rows.filter { it.monotonicTimeNanos != null }.sortedBy { it.monotonicTimeNanos }
        val profiles = readProfiles(timed, side, evidence).associateBy { it.at }
        val profileTimes = timed.mapNotNull { row ->
            row.monotonicTimeNanos?.takeIf { (row.payload as? ArchivedCompleteHpBarObserved)?.side == side }
        }.distinct()
        return cycles.filter { it.witness.side == "PLAYER" }.mapNotNull { cycle ->
            val receipt = cycle.witness.damageTicks.singleOrNull() ?: return@mapNotNull null
            val hit = receipt.observedAtNanos
            val release = cycle.witness.windowEndNanos
            if (release - hit !in 1..MAX_PENDING_TRAIL_NANOS ||
                profiles[hit]?.showsTrail(receipt) != true) return@mapNotNull null
            val through = profileTimes.filter { it in (hit + 1)..release }
            val interruption = timed.firstOrNull { row ->
                row.monotonicTimeNanos!! in (hit + 1)..release && breaksTrail(row, side, release)
            }?.monotonicTimeNanos
            val contradiction = through.firstOrNull { at ->
                sameRecipient(hit, at) && profiles[at]?.let { bar ->
                    bar.profile.backgroundMaskedColumns == 0 && !bar.showsTrail(receipt)
                } == true
            }
            val cutoff = listOfNotNull(interruption, contradiction).minOrNull()
            var lastArchive = hit
            for (at in through) {
                if (cutoff != null && at >= cutoff || at - lastArchive > MAX_TRAIL_PROFILE_GAP_NANOS ||
                    !sameRecipient(hit, at) || profiles[at]?.showsTrail(receipt) != true) break
                lastArchive = at
            }
            val lastReview = reviewedTrailEnd(cycle, hit, release, cutoff, trailReviews,
                reviewToSource, sameRecipient, recipientMatches)
            hit to ReplayPendingHpTrail(maxOf(lastArchive, lastReview ?: hit), cutoff)
        }.groupBy({ it.first }, { it.second }).mapNotNull { (at, candidates) ->
            candidates.singleOrNull()?.let { at to it }
        }.toMap()
    }

    private fun reviewedTrailEnd(
        cycle: ReplayFastMoveCycle,
        hit: Long,
        release: Long,
        cutoff: Long?,
        trailReviews: List<ReplayPendingHpTrailReview>,
        reviewToSource: (Long) -> Long?,
        sameRecipient: (Long, Long) -> Boolean,
        recipientMatches: (String, Long) -> Boolean,
    ): Long? {
        val proof = trailReviews.singleOrNull { it.useArticleId in cycle.witness.articleIds } ?: return null
        if (proof.damageArticleId !in cycle.witness.articleIds) return null
        val first = reviewToSource(proof.firstOrangeVideoNanos) ?: return null
        val last = reviewToSource(proof.lastOrangeVideoNanos) ?: return null
        return last.takeIf {
            first in maxOf(cycle.startedAtNanos, hit - REPLAY_TURN_NANOS)..hit &&
                last in hit..release && (cutoff == null || last < cutoff) && sameRecipient(first, last) &&
                recipientMatches(proof.recipientSpecies, first) && recipientMatches(proof.recipientSpecies, last)
        }
    }

    private fun breaksTrail(row: ArchivedRealityArticle, side: String, release: Long): Boolean {
        if (isReplayConnectionInterruption(row)) return true
        return when (val payload = row.payload) {
            is ArchivedActiveHpBarDamageTickMeasured -> payload.damagedSide == side
            is ArchivedFastMoveUseObserved -> payload.damagedSide == side
            is ArchivedActivePokemonFaintedWitnessed, is ArchivedAttackIncoming, is ArchivedGetReadyWitnessed,
            is ArchivedMatchEnded, is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
            is ArchivedScreenIgnoredByUser -> true
            is ArchivedChargeMoveUsedAnnounced -> row.monotonicTimeNanos != release
            else -> false
        }
    }

    private data class Bar(val at: Long, val fraction: Float, val profile: ArchivedCompleteHpBarObserved) {
        fun clear() = requireNotNull(profile.unmaskedUncertainColumns) <= profile.interiorColumns / 50
        fun matches(value: Float): Boolean = abs(fraction - value) * profile.interiorColumns <= BAR_COLUMN_TOLERANCE

        fun damageEndsNear(value: Float): Boolean =
            abs(value * profile.interiorColumns - profile.liveColumns - profile.damageColumns) <= BAR_COLUMN_TOLERANCE

        fun showsTrail(receipt: ReplayFastMoveDamage): Boolean =
            profile.backgroundMaskedColumns == 0 && profile.damageColumns > 0 &&
                matches(receipt.after) && damageEndsNear(receipt.before)
    }

    private fun readProfiles(
        rows: List<ArchivedRealityArticle>,
        side: String,
        evidence: ReplayHpEvidence,
        allowUncertainRemainder: Boolean = false,
    ): List<Bar> {
        val ordinary = rows.filter { it.sourceId == "${side}_ACTIVE_HP_BAR_WITNESS" &&
            (it.payload as? ArchivedActiveHpBarMeasured)?.side == side && evidence.supportsSurvivalAtCapture(it)
        }.groupBy { it.monotonicTimeNanos }
        return rows.mapNotNull { row ->
            val p = row.payload as? ArchivedCompleteHpBarObserved ?: return@mapNotNull null
            val uncertainty = if (allowUncertainRemainder) {
                if (!evidence.accepts(row) || p.backgroundMaskedColumns != 0 || p.coherentDamageColor == false)
                    return@mapNotNull null
                p.interiorColumns - p.liveColumns - p.damageColumns
            } else BAR_COLUMN_TOLERANCE
            if (row.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" || (row.confidence ?: 0f) !in .80f..1f ||
                !ReplaySliverExchange.whole(p, side) || p.status != "LIVE_COLOR" || p.liveColumns == 0 ||
                (p.unmaskedUncertainColumns ?: Int.MAX_VALUE) !in 0..uncertainty
            ) return@mapNotNull null
            val sample = ordinary[row.monotonicTimeNanos]?.singleOrNull()?.payload as? ArchivedActiveHpBarMeasured
                ?: return@mapNotNull null
            // Independent outlines can move by one or two pixels during the pan.
            // Only the repeated, anchored reversal uses this tolerance.
            val edgeTolerance = if (allowUncertainRemainder) 2 else 0
            // Compare an independently scaled fraction with integral column counts.
            val columns = sample.filledFraction * p.interiorColumns
            val measured = if (allowUncertainRemainder) kotlin.math.round(columns) else columns
            if (sample.sourceWidth != p.sourceWidth || sample.sourceHeight != p.sourceHeight ||
                abs(sample.barLeft - p.barLeft) > edgeTolerance || abs(sample.barRight - p.barRight) > edgeTolerance ||
                abs(sample.barTop - p.barTop) > 1 || abs(sample.barBottom - p.barBottom) > 1 ||
                abs(measured - p.liveColumns) > BAR_COLUMN_TOLERANCE
            ) return@mapNotNull null
            Bar(requireNotNull(row.monotonicTimeNanos), sample.filledFraction, p)
        }.groupBy { it.at }.values.mapNotNull { sameFrame -> sameFrame.distinct().singleOrNull() }
    }

    private fun countConfirmsFaint(
        faint: ArchivedRealityArticle,
        rows: List<ArchivedRealityArticle>,
        byId: Map<String, ArchivedRealityArticle>,
    ): Boolean {
        val count = (faint.predecessorIds + faint.evidenceReferences.orEmpty()).distinct().mapNotNull(byId::get)
            .filter { it.monotonicTimeNanos == faint.monotonicTimeNanos && it.sourceId == "PLAYER_POKE_BALLS_WITNESS" }
            .mapNotNull { it.payload as? ArchivedPlayerPokeBallCountMeasured }.singleOrNull() ?: return false
        val prior = rows.lastOrNull { it.monotonicTimeNanos!! < faint.monotonicTimeNanos!! &&
            it.sourceId == "PLAYER_POKE_BALLS_WITNESS" && it.payload is ArchivedPlayerPokeBallCountMeasured
        }?.payload as? ArchivedPlayerPokeBallCountMeasured ?: return false
        return count.maximumCount == prior.maximumCount && count.visibleCount in 1 until count.maximumCount &&
            prior.visibleCount == count.visibleCount + 1
    }

    private fun intervenes(row: ArchivedRealityArticle, release: Long, faint: Long, side: String): Boolean {
        if (isReplayConnectionInterruption(row)) return true
        return when (val payload = row.payload) {
            is ArchivedAttackIncoming, is ArchivedGetReadyWitnessed, is ArchivedMatchEnded,
            is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser,
            is ArchivedScreenIgnoredByUser -> true
            is ArchivedChargeMoveUsedAnnounced -> row.monotonicTimeNanos != release
            is ArchivedActivePokemonFaintedWitnessed -> payload.side == side || row.monotonicTimeNanos != faint
            is ArchivedFastMoveUseObserved -> row.monotonicTimeNanos!! > release &&
                (payload.damagedSide == side || row.monotonicTimeNanos < faint)
            else -> false
        }
    }

    private const val BAR_COLUMN_TOLERANCE = 3
    private const val MAX_TRAIL_PROFILE_GAP_NANOS = 750_000_000L
    private const val MAX_PENDING_TRAIL_NANOS = 12_000_000_000L
    private const val RETURN_SEARCH_NANOS = 6_000_000_000L
    private const val RESTORED_BAR_FAINTER_LEAD_NANOS = 500_000_000L
}
