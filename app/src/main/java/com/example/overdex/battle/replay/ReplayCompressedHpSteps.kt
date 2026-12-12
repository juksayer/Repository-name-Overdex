package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import kotlin.math.abs

/** An ordinary-play loss that already has distinct, corroborated levels in the archive.
 * Move cadence may place the steps, but never supplies evidence for a step. */
internal object ReplayCompressedHpSteps {
    const val BASIS = "REPLAY_COMPRESSED_HP_STEPS"
    private const val TOLERANCE = .015f
    private const val MIN_STEP = .025f

    data class DisplayStep(
        val before: Float,
        val after: Float,
        val replaceSamples: LongRange,
    )

    private data class Read(val at: Long, val row: ArchivedRealityArticle, val bar: ArchivedActiveHpBarMeasured,
                            val profileId: String?, val qualified: Boolean)

    fun fit(
        cycles: List<ReplayFastMoveCycle>,
        articles: List<ArchivedRealityArticle>,
        evidence: ReplayHpEvidence,
        uninterrupted: (Long, Long) -> Boolean,
        fixed: (ReplayFastMoveCycle) -> Boolean,
    ): List<ReplayFastMoveCycle> {
        if (cycles.none { it.witness.damageTicks.size >= 2 }) return cycles
        val rowsById = articles.associateBy { it.articleId }
        val profiles = articles.filter { it.payload is ArchivedCompleteHpBarObserved }
            .groupBy { (it.payload as ArchivedCompleteHpBarObserved).side to it.monotonicTimeNanos }
        val bars = articles.mapNotNull { row ->
            val bar = row.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (row.sourceId != "${bar.side}_ACTIVE_HP_BAR_WITNESS" ||
                row.confidence?.let { it in .80f..1f } != true || !evidence.accepts(row)) return@mapNotNull null
            // Older numeric readings have no fill color. For the three
            // endpoints require an agreeing independent whole-bar profile or
            // a positive color-qualified native reading.
            val profile = profiles[bar.side to at]?.singleOrNull()?.takeIf {
                val p = it.payload as ArchivedCompleteHpBarObserved
                it.sourceId == "COMPLETE_${bar.side}_HP_BAR_FRAME_WITNESS" &&
                    it.confidence?.let { c -> c in .80f..1f } == true &&
                    ReplaySliverExchange.whole(p, bar.side) && ReplaySliverExchange.inBattlePosition(p) &&
                    p.status == "LIVE_COLOR" && p.unmaskedUncertainColumns?.let { n -> n in 0..(2 - p.damageColumns) } == true &&
                    p.liveColumns > 0 && bar.sourceWidth == p.sourceWidth && bar.sourceHeight == p.sourceHeight &&
                    abs(p.barLeft - bar.barLeft) <= 2 && abs(p.barRight - bar.barRight) <= 2 &&
                    abs(p.barTop - bar.barTop) <= 2 && abs(p.barBottom - bar.barBottom) <= 2 &&
                    abs(bar.filledFraction * p.interiorColumns - p.liveColumns) <= 3f
            }
            Read(at, row, bar, profile?.articleId, profile != null || evidence.confirmsLiveHp(row))
        }.groupBy { it.bar.side }.mapValues { (_, reads) -> reads.sortedBy { it.at } }
        return cycles.groupBy { it.witness.side }.flatMap { (side, sameSide) ->
            val reads = bars[if (side == "PLAYER") "OPPONENT" else "PLAYER"].orEmpty()
            sameSide.flatMapIndexed { index, cycle ->
                if (fixed(cycle)) return@flatMapIndexed listOf(cycle)
                split(cycle, reads, rowsById, sameSide.getOrNull(index - 1),
                    sameSide.getOrNull(index + 1), evidence, uninterrupted) ?: listOf(cycle)
            }
        }.sortedBy { it.impactAtNanos }
    }

    private fun split(
        cycle: ReplayFastMoveCycle, reads: List<Read>, rowsById: Map<String, ArchivedRealityArticle>,
        previous: ReplayFastMoveCycle?, next: ReplayFastMoveCycle?, evidence: ReplayHpEvidence,
        uninterrupted: (Long, Long) -> Boolean,
    ): List<ReplayFastMoveCycle>? {
        val w = cycle.witness
        val duration = w.durationNanos ?: return null
        if (w.moveName == null || duration !in 1_000_000_000L..5_000_000_000L ||
            w.endsAtTerminalBoundary || w.damageTicks.map { it.observedAtNanos }.distinct().size < 2) return null
        val last = w.articleIds.mapNotNull(rowsById::get).filter {
            (it.payload as? ArchivedActiveHpBarDamageTickMeasured)?.damagedSide == reads.firstOrNull()?.bar?.side &&
                it.payload is ArchivedActiveHpBarDamageTickMeasured && evidence.acceptsSingleHit(it)
        }.maxByOrNull { it.monotonicTimeNanos ?: Long.MIN_VALUE } ?: return null
        val end = last.monotonicTimeNanos ?: return null
        val loss = last.payload as ArchivedActiveHpBarDamageTickMeasured
        if (end - cycle.impactAtNanos !in 1..(duration / 2) || loss.afterFraction <= TOLERANCE ||
            loss.beforeFraction - loss.afterFraction < MIN_STEP) return null

        fun agrees(read: Read, fraction: Float) = abs(read.bar.filledFraction - fraction) <= TOLERANCE
        val local = reads.filter { it.at in maxOf(w.windowStartNanos, end - 3 * duration)..minOf(w.windowEndNanos - 1, end + 1_250_000_000L) }
        val low = local.firstOrNull { it.at > end && it.qualified && agrees(it, loss.afterFraction) } ?: return null
        val middle = local.lastOrNull { it.at < end && agrees(it, loss.beforeFraction) } ?: return null
        // A transient draining level must not create an extra beat. Require
        // two separated native samples of the intervening level.
        val earlyMiddle = local.lastOrNull {
            it.at in (end - duration)..(middle.at - 90_000_000L) && agrees(it, loss.beforeFraction)
        } ?: return null
        if (!earlyMiddle.qualified && !middle.qualified) return null
        val start = end - 2 * duration
        val firstImpact = end - duration
        if (start < w.windowStartNanos || previous?.impactAtNanos?.let { it > start } == true ||
            next?.startedAtNanos?.let { it < low.at } == true || middle.at < firstImpact ||
            !uninterrupted(start, low.at)) return null
        val high = local.lastOrNull { it.at <= firstImpact && it.qualified && it.bar.filledFraction >= loss.beforeFraction + MIN_STEP }
            ?: return null
        if (firstImpact - high.at > 1_250_000_000L) return null
        val firstDrop = high.bar.filledFraction - loss.beforeFraction
        val secondDrop = loss.beforeFraction - loss.afterFraction
        if (firstDrop !in (secondDrop * .75f)..(secondDrop * 1.25f)) return null
        if (local.filter { it.at in high.at..low.at }.any { read ->
                !replayHpBaselineContinues(high.bar, read.bar) ||
                    when {
                        read.at <= firstImpact -> !agrees(read, high.bar.filledFraction)
                        read.at < end -> !agrees(read, loss.beforeFraction)
                        else -> !agrees(read, loss.afterFraction)
                    }
            }) return null
        val replaced = firstImpact..low.at
        return listOf(
            ReplayFastMoveCycle(w.copy(observedAtNanos = earlyMiddle.at,
                evidenceKinds = setOf(BASIS),
                articleIds = listOfNotNull(high.row.articleId, high.profileId, earlyMiddle.row.articleId,
                    earlyMiddle.profileId, middle.row.articleId, middle.profileId).toSet(),
                sourceTimesNanos = setOf(earlyMiddle.at, middle.at), damageTicks = emptyList(),
                archivedUseWithDamage = false, supportedReferenceGain = null),
                start, firstImpact, timingAdjusted = true, cadenceSourceArticleIds = w.articleIds,
                hpDisplayStep = DisplayStep(high.bar.filledFraction, loss.beforeFraction, replaced)),
            cycle.copy(witness = w.copy(evidenceKinds = w.evidenceKinds + BASIS,
                articleIds = w.articleIds + listOfNotNull(low.row.articleId, low.profileId),
                damageTicks = listOf(ReplayFastMoveDamage(end, loss.beforeFraction, loss.afterFraction))),
                startedAtNanos = firstImpact, impactAtNanos = end, timingAdjusted = true,
                hpDisplayStep = DisplayStep(loss.beforeFraction, loss.afterFraction, replaced)),
        )
    }
}
