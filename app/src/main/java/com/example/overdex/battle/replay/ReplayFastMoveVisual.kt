package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.MatchArchive
import kotlinx.serialization.Serializable

/** Source-video samples for the appearance and effect of an already supported attack. */
@Serializable
data class ReplayFastMoveVisualReview(
    val side: String,
    val species: String,
    val move: String,
    val useArticleId: String,
    val onsetVideoNanos: Long,
    val peakVideoNanos: Long,
    val settledVideoNanos: Long,
    val effectVideoNanos: Long,
) {
    internal fun hasSource(archive: MatchArchive): Boolean {
        val row = archive.articles.singleOrNull { it.matchId == archive.matchId && it.articleId == useArticleId }
            ?: return false
        val use = row.payload as? ArchivedFastMoveUseObserved ?: return false
        // The live species label may precede recognition of a switch. Resolve
        // the actor through Replay's appearance at the reviewed times below.
        return side in setOf("PLAYER", "OPPONENT") && use.attackingSide == side &&
            use.damagedSide in setOf("PLAYER", "OPPONENT") && use.damagedSide != side &&
            row.monotonicTimeNanos != null
    }
}

internal data class ReplayFastMoveVisualInterval(
    val cycle: ReplayFastMoveCycle,
    val onsetAtNanos: Long,
    val peakAtNanos: Long,
    val settledAtNanos: Long,
    val effectAtNanos: Long,
) {
    fun bodyProgressAt(cursor: Long): Float? = when (cursor) {
        in onsetAtNanos until peakAtNanos -> fraction(cursor, onsetAtNanos, peakAtNanos)
        in peakAtNanos until settledAtNanos -> 1f - fraction(cursor, peakAtNanos, settledAtNanos)
        else -> null
    }

    fun artworkProgressAt(cursor: Long): Float? =
        if (cursor in effectAtNanos..maxOf(cycle.impactAtNanos, cycle.visibleUntilNanos - 1))
            fraction(cursor, effectAtNanos, cycle.impactAtNanos).coerceAtMost(1f)
        else null

    fun matches(action: ReplayFastMoveAction): Boolean =
        action.side == cycle.witness.side && action.startedAtNanos == cycle.startedAtNanos &&
            action.impactAtNanos == cycle.impactAtNanos && action.sourceArticleIds == cycle.witness.articleIds

    private fun fraction(cursor: Long, from: Long, until: Long) = (cursor - from).toFloat() / (until - from)
}

internal object ReplayFastMoveVisual {
    fun resolve(
        review: ReplayFastMoveVisualReview,
        videoAtGoNanos: Long,
        toReplayTime: (Long) -> Long?,
        cycles: List<ReplayFastMoveCycle>,
        canBridgeBoundary: (ReplayFastMoveCycle, Long) -> Boolean = { _, _ -> false },
        actorMatches: (side: String, species: String, from: Long, through: Long) -> Boolean,
    ): ReplayFastMoveVisualInterval? {
        if (videoAtGoNanos !in 0..MAX_RECORDING_NANOS || review.species.isBlank() ||
            review.move.isBlank() || review.useArticleId.isBlank()) return null
        val cycle = cycles.singleOrNull { cycle ->
            val use = cycle.witness
            use.side == review.side && use.moveName.equals(review.move, ignoreCase = true) &&
                review.useArticleId in use.articleIds && ReplayFastMoveRhythm.INFERRED !in use.evidenceKinds
        } ?: return null
        val sourceSamples = listOf(review.onsetVideoNanos, review.peakVideoNanos, review.settledVideoNanos, review.effectVideoNanos)
        if (sourceSamples.any { it !in videoAtGoNanos..MAX_RECORDING_NANOS }) return null
        val (onset, peak, settled, effect) = sourceSamples.map { toReplayTime(it) ?: return null }
        val impact = cycle.impactAtNanos
        val first = minOf(onset, effect)
        val last = maxOf(settled, impact)
        // A scheduling boundary can come from a late HP reading. A reviewed
        // onset may lead it by one turn if the actor can perform throughout.
        val earlyBy = maxOf(cycle.witness.windowStartNanos, first) - first
        if (onset >= peak || peak >= settled || onset >= impact || effect >= impact ||
            (earlyBy > REPLAY_TURN_NANOS && !canBridgeBoundary(cycle, first)) || last > cycle.witness.windowEndNanos ||
            last - first > MAX_VISUAL_SPAN_NANOS || !actorMatches(review.side, review.species, first, last)) return null
        // One reviewed display interval cannot also cover another same-side landing.
        if (cycles.any { it != cycle && it.witness.side == review.side && it.impactAtNanos in first..last }) return null
        return ReplayFastMoveVisualInterval(cycle, onset, peak, settled, effect)
    }

    private const val MAX_RECORDING_NANOS = 3_600_000_000_000L
    private const val MAX_VISUAL_SPAN_NANOS = 10 * REPLAY_TURN_NANOS
}
