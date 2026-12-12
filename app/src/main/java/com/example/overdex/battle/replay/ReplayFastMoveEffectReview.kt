package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.Serializable

/** The visible fire of one archived Incinerate, independently of the HP receipt. */
@Serializable
data class ReplayFastMoveEffectReview(
    val side: String,
    val attacker: String,
    val recipient: String,
    val useArticleId: String,
    val firstFireVideoNanos: Long,
    val reachesRecipientVideoNanos: Long,
    val firstClearVideoNanos: Long,
    val recipientHp: ReplayFastMoveHpVisualReview? = null,
    val peerMatchId: String? = null,
) {
    internal fun hasSource(archive: MatchArchive): Boolean {
        if (peerMatchId != null) {
            if (peerMatchId == archive.matchId || side !in setOf("PLAYER", "OPPONENT")) return false
            return archive.articles.any { it.matchId == archive.matchId && it.articleId == recipientHp?.completeBarArticleId }
        }
        val row = archive.articles.singleOrNull { it.matchId == archive.matchId && it.articleId == useArticleId }
            ?: return false
        val use = row.payload as? ArchivedFastMoveUseObserved ?: return false
        return row.sourceId == "FAST_MOVE_USE_INTERPRETER" && row.monotonicTimeNanos != null &&
            side in setOf("PLAYER", "OPPONENT") && use.attackingSide == side &&
            use.damagedSide in setOf("PLAYER", "OPPONENT") && use.damagedSide != side
    }

    internal fun resolve(
        cycles: List<ReplayFastMoveCycle>,
        at: (Long) -> Long?,
        canBridgeBoundary: (ReplayFastMoveCycle, Long) -> Boolean,
        supportsExchange: (from: Long, through: Long) -> Boolean,
    ): ReplayFastMoveEffect? {
        val cycle = cycles.singleOrNull {
            it.witness.side == side && it.witness.moveName.equals("Incinerate", true) &&
                useArticleId in it.witness.articleIds && ReplayFastMoveRhythm.INFERRED !in it.witness.evidenceKinds
        } ?: return null
        val launch = at(firstFireVideoNanos) ?: return null
        val arrival = at(reachesRecipientVideoNanos) ?: return null
        val clear = at(firstClearVideoNanos) ?: return null
        val through = maxOf(clear - 1, cycle.impactAtNanos)
        if (launch > arrival || arrival >= clear || clear - launch > MAX_FIRE_NANOS ||
            (launch < cycle.witness.windowStartNanos - REPLAY_TURN_NANOS && !canBridgeBoundary(cycle, launch)) ||
            launch >= cycle.impactAtNanos || through > cycle.witness.windowEndNanos ||
            !supportsExchange(launch, through) ||
            cycles.any { it != cycle && it.witness.side == side && it.impactAtNanos in launch..through }) return null
        return ReplayFastMoveEffect(cycle, launch, arrival, clear)
    }

    internal fun resolvePairedHp(
        clock: ReplayCalibratedVideoClock,
        observation: PairedReplayObservation,
        mappedReceipt: Long,
        pairTolerance: Long,
        row: (String) -> com.example.overdex.battle.archive.ArchivedRealityArticle?,
    ): ReplayFastMoveHpVisual? {
        if (observation.archiveId != peerMatchId || observation.article.articleId != useArticleId ||
            observation.side != side) return null
        val support = observation.fastMove ?: return null
        if (!support.recipient.speciesName.equals(recipient, true) ||
            !support.attacker.speciesName.substringBefore(" (").equals(attacker.substringBefore(" ("), true)) return null
        return recipientHp?.resolvePaired(this, clock, support.damageArticle, mappedReceipt, pairTolerance, row)
    }

    private companion object {
        const val MAX_FIRE_NANOS = 3_000_000_000L
    }
}

internal data class ReplayFastMoveEffect(
    val cycle: ReplayFastMoveCycle,
    val launch: Long,
    val arrival: Long,
    val clear: Long,
    val fadeStart: Long = arrival,
) {
    fun artworkAt(cursor: Long): ReplayFastMoveArtwork? {
        if (cursor !in minOf(launch, cycle.startedAtNanos) until maxOf(clear, cycle.visibleUntilNanos)) return null
        val scheduled = cycle.actionAt(cycle.startedAtNanos) ?: return null
        if (cursor !in launch until clear) return ReplayFastMoveArtwork(scheduled, null)
        val travel = if (cursor >= arrival) 1f else (cursor - launch).toFloat() / (arrival - launch)
        val fade = ((cursor - fadeStart).toDouble() / (clear - fadeStart)).coerceIn(0.0, 1.0).toFloat()
        return ReplayFastMoveArtwork(scheduled, travel, effectFade = fade)
    }
}
