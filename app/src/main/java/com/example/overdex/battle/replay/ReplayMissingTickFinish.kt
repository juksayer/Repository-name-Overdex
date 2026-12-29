package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import kotlin.math.abs

/** Infer a missing reception from the next beat, an independent bar change and the last combatant's cry. */
internal object ReplayMissingTickFinish {
    const val BASIS = "INFERRED_FAST_MOVE_FROM_SLIVER_CADENCE_AND_DEPARTURE_CRY"
    private const val SECOND = 1_000_000_000L

    const val CAPTURE_GRACE_NANOS = 25_000_000L

    // The candidate window allows capture jitter. It never changes a source
    // clock or admits an attack that occurred after the departure.
    fun eligible(lastAttack: Long, faint: Long, duration: Long): Boolean =
        within(lastAttack, faint, duration, CAPTURE_GRACE_NANOS)

    fun strictlyEligible(lastAttack: Long, faint: Long, duration: Long): Boolean =
        within(lastAttack, faint, duration, 0L)

    private fun within(lastAttack: Long, faint: Long, duration: Long, grace: Long): Boolean =
        duration in 1..(10 * SECOND) && faint >= lastAttack &&
            runCatching { Math.subtractExact(faint, lastAttack) }.getOrNull()?.let { it <= 2 * duration + grace } == true

    fun resolve(
        rows: List<ArchivedRealityArticle>, identities: List<ArchivedRealityArticle>, changes: List<ReplaySliverChange>, cycles: List<ReplayFastMoveCycle>,
        actor: (String, Long) -> ReplayCombatant?, appearance: (String, Long) -> Long,
        sameExchange: (Long, Long) -> Boolean,
    ): ReplayFinishingFastAssociation? {
        val result = rows.singleOrNull { it.payload is ArchivedMatchEnded } ?: return null
        val side = when ((result.payload as ArchivedMatchEnded).result) {
            "WIN" -> "OPPONENT"
            "LOSS" -> "PLAYER"
            else -> return null
        }
        val attacker = if (side == "OPPONENT") "PLAYER" else "OPPONENT"
        val end = result.monotonicTimeNanos!!
        val change = changes.lastOrNull { it.recipientSide == side && it.at <= end } ?: return null
        val hit = change.at
        val bar = change.damage.payload as ArchivedCompleteHpBarObserved
        if (bar.unmaskedUncertainColumns !in 0..1) return null
        val owner = actor(attacker, hit) ?: return null
        val target = actor(side, hit) ?: return null
        if (owner.speciesId == null || target.speciesId == null || owner.speciesId == target.speciesId) return null
        val ownerSince = appearance(attacker, hit)
        val targetSince = appearance(side, hit)
        val ownership = ReplaySliverExchange.ownership(change, rows, actor, appearance) ?: return null
        val cry = rows.singleOrNull { row ->
            val sound = row.payload as? ArchivedBattleCryLocalized
            sound?.speciesId == target.speciesId && sound.correlation >= .95f && row.monotonicTimeNanos!! in hit..end
        } ?: return null
        val faint = cry.monotonicTimeNanos!!
        if (end - faint > 20 * SECOND || appearance(side, end) != targetSince || appearance(attacker, faint) != ownerSince) return null
        val entrance = rows.lastOrNull { row ->
            val sound = row.payload as? ArchivedBattleCryLocalized
            sound?.speciesId == target.speciesId && sound.correlation >= .9f &&
                row.monotonicTimeNanos!! + sound.durationNanos < hit
        } ?: return null
        fun ballCount(row: ArchivedRealityArticle): Int? = when (val p = row.payload) {
            is ArchivedPlayerPokeBallCountMeasured -> p.visibleCount.takeIf { side == "PLAYER" && p.maximumCount == 3 }
            is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount.takeIf {
                side == "OPPONENT" && p.maximumCount == 3 && p.resource == "POKE_BALLS" }
            else -> null
        }
        val badge = rows.lastOrNull { it.monotonicTimeNanos!! <= hit && ballCount(it) != null } ?: return null
        if (ballCount(badge) != 1 || hit - badge.monotonicTimeNanos!! > 30 * SECOND) return null

        val references = rows.associateBy { it.articleId }
        val uses = rows.filter { row ->
            val use = row.payload as? ArchivedFastMoveUseObserved
            use?.attackingSide == attacker && use.damagedSide == side && use.attackerSpeciesName == owner.speciesName &&
                row.monotonicTimeNanos!! in maxOf(targetSince, ownerSince) until hit
        }
        val ticks = uses.flatMap { use ->
            (use.predecessorIds.orEmpty() + use.evidenceReferences.orEmpty()).distinct().mapNotNull { id ->
                references[id]?.takeIf { row ->
                    (row.payload as? ArchivedActiveHpBarDamageTickMeasured)?.damagedSide == side &&
                        row.monotonicTimeNanos == use.monotonicTimeNanos
                }?.let { use to it }
            }
        }.distinctBy { it.second.articleId }.sortedBy { it.second.monotonicTimeNanos }
        val (anchorUse, tick) = ticks.lastOrNull() ?: return null
        val anchor = tick.monotonicTimeNanos!!
        val identity = identities.lastOrNull { row ->
            val p = row.payload as? ArchivedFastMoveIdentified
            p?.side == attacker && p.speciesName == owner.speciesName && row.monotonicTimeNanos!! <= anchor
        } ?: return null
        val move = identity.payload as ArchivedFastMoveIdentified
        val duration = move.moveDurationNanos
        if (duration !in REPLAY_TURN_NANOS..10 * REPLAY_TURN_NANOS || !eligible(anchor, faint, duration) || abs(hit - anchor - duration) > minOf(duration / 4, 100_000_000L)) return null
        if (!sameExchange(anchor, faint) || rows.any { row ->
                val time = row.monotonicTimeNanos!!
                val afterAnchor = time in (anchor + 1)..faint
                if (afterAnchor && (isReplayConnectionInterruption(row) || isReplayPlayerChargeCue(row) ||
                        isReplayAttackIncomingCue(row))) return@any true
                when (val p = row.payload) {
                    is ArchivedFastMoveUseObserved -> afterAnchor && time != hit &&
                        p.attackingSide == attacker && p.damagedSide == side
                    is ArchivedVisualCaptureGapObserved -> time >= anchor && time - p.durationNanos <= faint
                    is ArchivedAttackIncoming, is ArchivedGetReadyWitnessed, is ArchivedChargeMoveUsedAnnounced,
                    is ArchivedChargedMoveEnergySpent, is ArchivedChargeMoveQteVibrationPatternInferred -> time in (anchor + 1)..faint
                    is ArchivedRawText -> time in (anchor + 1)..faint && row.sourceId.startsWith("ANNOUNCEMENT") &&
                        (p.value.contains("attack incoming", true) || p.value.contains(" used ", true) || p.value.contains("blocked!", true))
                    is ArchivedCompleteHpBarObserved -> time in hit..end && p.side == side && p.liveColumns > 0 &&
                        p.status == "LIVE_COLOR" && ReplaySliverExchange.inBattlePosition(p)
                    else -> false
                }
            }) return null
        val remaining = maxOf((tick.payload as ArchivedActiveHpBarDamageTickMeasured).afterFraction,
            (change.liveMeasurement.payload as ArchivedActiveHpBarMeasured).filledFraction)
        val comparable = ticks.takeLastWhile { anchor - it.second.monotonicTimeNanos!! <= 4 * duration &&
            sameExchange(it.second.monotonicTimeNanos!!, anchor) }
        if (comparable.size < 2 || remaining <= 0f || comparable.any {
                (it.second.payload as ArchivedActiveHpBarDamageTickMeasured).lostFraction <= remaining }) return null

        val matching = cycles.filter { it.witness.side == attacker && it.impactAtNanos == hit }
        if (matching.size > 1 || matching.any { it.witness.moveName != move.moveName }) return null
        val moveIds = listOf(change.damage.articleId) + matching.flatMap { it.witness.articleIds }
        return ReplayFinishingFastAssociation(attacker, owner.speciesName, side, target.speciesName, targetSince,
            move.moveName, hit, hit, faint, moveIds.distinct(), ownership + listOf(identity.articleId, anchorUse.articleId,
                change.live.articleId, change.liveMeasurement.articleId) + comparable.flatMap { listOf(it.first.articleId, it.second.articleId) },
            listOf(entrance.articleId, badge.articleId, cry.articleId, result.articleId), ownerSince, basis = BASIS,
            departedBy = ReplayTimeBound(faint, cry.articleId))
    }
}
