package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser
import kotlin.math.abs

/** Excludes a disputed centered sample from opponent HP display using a witnessed two-sided return. */
internal object ReplayCameraHpOwnership {
    /** Article IDs of disputed samples paired with the first verified ordinary return. */
    fun contradictedOpponentReads(
        rows: List<ArchivedRealityArticle>,
        evidence: ReplayHpEvidence,
        sameBattlefieldAppearances: (Long, Long) -> Boolean,
    ): Map<String, Long> {
        val cameraReads = rows.filter { row ->
            val hp = row.payload as? ArchivedActiveHpBarMeasured
            row.sourceId == "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS" && hp?.side == "OPPONENT" &&
                row.monotonicTimeNanos != null && evidence.supportsSurvivalAtCapture(row)
        }
        if (cameraReads.isEmpty()) return emptyMap()
        return buildMap {
            for (match in cameraReads.groupBy { it.matchId }.values) {
                val matchRows = rows.filter { it.matchId == match.first().matchId && it.monotonicTimeNanos != null }
                    .sortedBy { it.monotonicTimeNanos }
                val complete = matchRows.filter { it.payload is ArchivedCompleteHpBarObserved }.groupBy { it.monotonicTimeNanos }
                val returned = normalPairs(matchRows, evidence)
                for (camera in match) {
                    val hit = requireNotNull(camera.monotonicTimeNanos)
                    val reading = camera.payload as ArchivedActiveHpBarMeasured
                    val profile = complete[hit].orEmpty().singleOrNull { row ->
                        val p = row.payload as ArchivedCompleteHpBarObserved
                        p.side == "OPPONENT" && row.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" &&
                            sameBar(reading, p) && row.evidenceReferences.orEmpty().any(camera.evidenceReferences.orEmpty()::contains)
                    } ?: continue
                    val p = profile.payload as ArchivedCompleteHpBarObserved
                    if (!centeredDisputedBar(profile, p, reading)) continue
                    val release = supportedRelease(matchRows, hit) ?: continue
                    val pair = returned.asSequence().filter { it.at > hit && it.at - hit <= RETURN_WINDOW_NANOS }.take(2).toList()
                    if (pair.size < 2) continue
                    val (first, next) = pair
                    if (!confirmedOpponentBar(complete[first.at].orEmpty(), first.opponent) ||
                        !sameBattlefieldAppearances(release, next.at) ||
                        matchRows.any { row -> row.monotonicTimeNanos!! in (release + 1)..next.at &&
                            breaksOwnershipCheck(row, hit, evidence) }
                    ) continue
                    if (pair.all { returnedBar ->
                            returnedBar.opponent.sourceWidth == p.sourceWidth && returnedBar.opponent.sourceHeight == p.sourceHeight &&
                                reading.filledFraction + MIN_CONTRADICTION <= returnedBar.opponent.filledFraction &&
                                agreesWithinTwoColumns(reading.filledFraction, returnedBar.player)
                        } &&
                        agreesWithinTwoColumns(first.player.filledFraction, next.player) &&
                        agreesWithinTwoColumns(first.opponent.filledFraction, next.opponent)
                    ) put(camera.articleId, first.at)
                }
            }
        }
    }

    private data class NormalPair(val at: Long, val player: ArchivedActiveHpBarMeasured, val opponent: ArchivedActiveHpBarMeasured)

    private fun normalPairs(rows: List<ArchivedRealityArticle>, evidence: ReplayHpEvidence): List<NormalPair> =
        rows.mapNotNull { row ->
            val bar = row.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
            val width = bar.sourceWidth ?: return@mapNotNull null
            if (row.sourceId != "${bar.side}_ACTIVE_HP_BAR_WITNESS" || !evidence.supportsSurvivalAtCapture(row) ||
                bar.barLeft < 0 || bar.barRight >= width || bar.barTop < 0 ||
                bar.sourceHeight?.let { bar.barBottom < it } != true ||
                (bar.side == "PLAYER" && bar.barRight > width / 2) ||
                (bar.side == "OPPONENT" && bar.barLeft < width / 2)) return@mapNotNull null
            requireNotNull(row.monotonicTimeNanos) to bar
        }.groupBy({ it.first }, { it.second }).mapNotNull { (at, bars) ->
            val player = bars.singleOrNull { it.side == "PLAYER" } ?: return@mapNotNull null
            val opponent = bars.singleOrNull { it.side == "OPPONENT" } ?: return@mapNotNull null
            NormalPair(at, player, opponent).takeIf {
                player.sourceWidth == opponent.sourceWidth && player.sourceHeight == opponent.sourceHeight
            }
        }

    private fun centeredDisputedBar(
        row: ArchivedRealityArticle,
        p: ArchivedCompleteHpBarObserved,
        reading: ArchivedActiveHpBarMeasured,
    ): Boolean =
        (row.confidence ?: 0f) >= .80f && ReplaySliverExchange.whole(p) && p.status == "LIVE_COLOR" &&
            p.barLeft < p.sourceWidth / 2 && p.barRight > p.sourceWidth / 2 &&
            p.liveColumns > MIN_LIVE_COLUMNS && reading.filledFraction * p.interiorColumns > MIN_LIVE_COLUMNS &&
            p.backgroundMaskedColumns == 0 && p.unmaskedUncertainColumns == 0

    private fun confirmedOpponentBar(rows: List<ArchivedRealityArticle>, bar: ArchivedActiveHpBarMeasured): Boolean =
        rows.singleOrNull { (it.payload as ArchivedCompleteHpBarObserved).side == "OPPONENT" }
            ?.let { row ->
                val p = row.payload as ArchivedCompleteHpBarObserved
                row.sourceId == "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" && (row.confidence ?: 0f) >= .80f &&
                    ReplaySliverExchange.whole(p) && ReplaySliverExchange.inBattlePosition(p) && sameBar(bar, p) &&
                    p.status == "LIVE_COLOR" && p.liveColumns > MIN_LIVE_COLUMNS && p.damageColumns == 0 &&
                    p.backgroundMaskedColumns == 0 && (p.unmaskedUncertainColumns ?: Int.MAX_VALUE) <= RETURN_COLUMN_TOLERANCE &&
                    abs(p.interiorColumns * bar.filledFraction - p.liveColumns) <= RETURN_COLUMN_TOLERANCE
            } == true

    private fun sameBar(bar: ArchivedActiveHpBarMeasured, profile: ArchivedCompleteHpBarObserved): Boolean =
        bar.sourceWidth == profile.sourceWidth && bar.sourceHeight == profile.sourceHeight &&
            bar.barLeft == profile.barLeft && bar.barRight == profile.barRight &&
            abs(bar.barTop - profile.barTop) <= 1 && abs(bar.barBottom - profile.barBottom) <= 1

    private fun agreesWithinTwoColumns(value: Float, bar: ArchivedActiveHpBarMeasured): Boolean =
        abs(value - bar.filledFraction) * (bar.barRight - bar.barLeft - 4) <= 2f

    private fun supportedRelease(rows: List<ArchivedRealityArticle>, hit: Long): Long? {
        val release = rows.lastOrNull { row ->
            row.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" && row.payload is ArchivedChargeMoveUsedAnnounced &&
                hit - row.monotonicTimeNanos!! in 0..RELEASE_LOOKBACK_NANOS
        }?.monotonicTimeNanos ?: return null
        val owner = rows.filter { row ->
            row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" && row.monotonicTimeNanos == release
        }.mapNotNull { it.payload as? ArchivedChargedMoveEnergySpent }.singleOrNull() ?: return null
        return release.takeIf { owner.side == "PLAYER" && owner.moveName.isNotBlank() }
    }

    private fun breaksOwnershipCheck(row: ArchivedRealityArticle, cameraAt: Long, evidence: ReplayHpEvidence): Boolean {
        if (isReplayAttackIncomingCue(row) || isReplayPlayerChargeCue(row) || isReplayConnectionInterruption(row)) return true
        return when (val payload = row.payload) {
            is ArchivedActivePokemonFaintedWitnessed, is ArchivedMatchStarted, is ArchivedMatchEnded,
            is ArchivedChargeMoveUsedAnnounced, is ArchivedObservationRestartedByUser,
            is ArchivedObservationSessionStoppedByUser, is ArchivedScreenIgnoredByUser -> true
            is ArchivedActiveHpBarDamageTickMeasured -> row.monotonicTimeNanos!! >= cameraAt &&
                payload.damagedSide == "OPPONENT" && evidence.acceptsSingleHit(row)
            else -> false
        }
    }

    private const val MIN_LIVE_COLUMNS = 4
    private const val RETURN_COLUMN_TOLERANCE = 3
    private const val MIN_CONTRADICTION = .12f
    private const val RELEASE_LOOKBACK_NANOS = 4_000_000_000L
    private const val RETURN_WINDOW_NANOS = 1_500_000_000L
}
