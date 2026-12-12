package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Calibrated reception of an existing Fast Move. The recording need not show when its flight began. */
@Serializable
data class ReplayFastMoveReceptionReview(
    val side: String,
    val attacker: String,
    val recipient: String,
    val move: String,
    val useArticleId: String,
    val damageArticleId: String,
    val lastBeforeLossVideoNanos: Long,
    val firstLossVideoNanos: Long,
    val peerMatchId: String? = null,
    val paint: Paint? = null,
) {
    @Serializable
    data class Paint(
        val sourceWidth: Int,
        val sourceHeight: Int,
        val samples: List<ReplayFastMoveHpVisualReview.Sample>,
        val beforeHpArticleId: String? = null,
        val afterHpArticleId: String? = null,
        val resumed: ResumedPaint? = null,
    )

    @Serializable
    data class ResumedPaint(
        val chargeArticleId: String,
        val samples: List<ReplayFastMoveHpVisualReview.Sample>,
    )

    private val receivingSide get() = if (side == "PLAYER") "OPPONENT" else "PLAYER"

    /** Paired citations stay provisional here until the paired archive proves the use and HP receipt. */
    internal fun hasSource(row: (String) -> ArchivedRealityArticle?, archiveMatchId: String): Boolean {
        if (!validReview()) return false
        val peer = peerMatchId
        if (peer != null) return peer.isNotBlank() && peer != archiveMatchId &&
            row(useArticleId) == null && row(damageArticleId) == null
        val use = row(useArticleId) ?: return false
        val damage = row(damageArticleId) ?: return false
        return use.matchId == archiveMatchId && sourceDamage(use, damage, side, receivingSide) != null
    }

    internal fun resolveLocal(
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
        cycle: ReplayFastMoveCycle,
        supportsExchange: (Long, Long) -> Boolean,
        supportsPaintRecipient: (Long, Long) -> Boolean = supportsExchange,
        supportsChargePaint: (String, LongRange) -> Boolean = { _, _ -> false },
    ): ReplayFastMoveReception? {
        val witness = cycle.witness
        if (peerMatchId != null || !validReview() || witness.side != side || !witness.moveName.equals(move, true) ||
            ReplayFastMoveRhythm.INFERRED in witness.evidenceKinds ||
            useArticleId !in witness.articleIds || damageArticleId !in witness.articleIds) return null
        val use = row(useArticleId) ?: return null
        val damage = row(damageArticleId) ?: return null
        val tick = sourceDamage(use, damage, side, receivingSide) ?: return null
        val receipt = damage.monotonicTimeNanos ?: return null
        if (witness.damageTicks.distinct().singleOrNull()?.let { accepted ->
                accepted.observedAtNanos == receipt && abs(accepted.before - tick.beforeFraction) <= .001f &&
                    abs(accepted.after - tick.afterFraction) <= .001f
            } != true) return null
        // The raw use can carry a stale species label. Only the prepared use
        // and its independently established exchange can authorize that timing.
        return resolve(clock, row, tick, receipt, 0L, supportsExchange, supportsPaintRecipient, supportsChargePaint)
    }

    internal fun resolvePeer(
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
        observation: PairedReplayObservation,
        mappedReceipt: Long,
        pairResidualNanos: Long,
        supportsExchange: (Long, Long) -> Boolean,
        supportsPaintRecipient: (Long, Long) -> Boolean = supportsExchange,
        supportsChargePaint: (String, LongRange) -> Boolean = { _, _ -> false },
    ): ReplayFastMoveReception? {
        val support = observation.fastMove ?: return null
        if (!validReview() || peerMatchId != observation.archiveId || observation.article.matchId != observation.archiveId ||
            observation.kind != PairedReplayObservation.Kind.FAST_MOVE || observation.side != side ||
            support.attacker.side != receivingSide || support.recipient.side != side ||
            !nameMatches(support.attacker, attacker) || !nameMatches(support.recipient, recipient) ||
            !support.moveName.equals(move, true) || pairResidualNanos !in 0..MAX_PAIR_RESIDUAL_NANOS) return null
        val tick = sourceDamage(observation.article, support.damageArticle, receivingSide, side) ?: return null
        return resolve(clock, row, tick, mappedReceipt, pairResidualNanos, supportsExchange, supportsPaintRecipient, supportsChargePaint)
    }

    private fun resolve(
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
        tick: ArchivedActiveHpBarDamageTickMeasured,
        receipt: Long,
        residual: Long,
        supportsExchange: (Long, Long) -> Boolean,
        supportsPaintRecipient: (Long, Long) -> Boolean,
        supportsChargePaint: (String, LongRange) -> Boolean,
    ): ReplayFastMoveReception? {
        val beforeRange = clock.nativeVideoToArchiveRangeNanos(lastBeforeLossVideoNanos) ?: return null
        val impactRange = clock.nativeVideoToArchiveRangeNanos(firstLossVideoNanos) ?: return null
        val before = clock.nativeVideoToArchiveNanos(lastBeforeLossVideoNanos) ?: return null
        val impact = clock.nativeVideoToArchiveNanos(firstLossVideoNanos) ?: return null
        if (receipt !in (beforeRange.first - residual)..(impactRange.last + MAX_RECEIPT_DELAY_NANOS + residual) ||
            !supportsExchange(minOf(before, receipt), maxOf(impact, receipt))) return null
        val hp = paint?.resolve(clock, row, tick, receipt, supportsPaintRecipient, supportsChargePaint)
        return ReplayFastMoveReception(impact, before, beforeRange.first..impactRange.last, receipt, hp)
    }

    private fun Paint.resolve(
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
        tick: ArchivedActiveHpBarDamageTickMeasured,
        receipt: Long,
        supportsRecipient: (Long, Long) -> Boolean,
        supportsChargePaint: (String, LongRange) -> Boolean,
    ): ReplayFastMoveHpVisual? {
        if (sourceWidth !in 240..4320 || sourceHeight !in 320..8640 || samples.size !in 2..90) return null
        // The last readable fill can bound the hit even if glare covers a cap.
        // In that case start the whole-bar paint only when it becomes readable.
        val impactIndex = when (samples.first().videoNanos) {
            lastBeforeLossVideoNanos -> 1
            firstLossVideoNanos -> 0
            else -> return null
        }
        val impactSample = samples[impactIndex]
        if (impactSample.videoNanos != firstLossVideoNanos || impactSample.orangeColumns <= 0 ||
            impactIndex == 1 && impactSample.liveFraction >= samples.first().liveFraction ||
            samples.last().videoNanos - firstLossVideoNanos !in 0..MAX_PAINT_DURATION_NANOS) return null
        val frames = samples.mapIndexed { index, sample ->
            val prior = samples.getOrNull(index - 1)
            val expected = if (index < impactIndex) tick.beforeFraction else tick.afterFraction
            if (!validPaintSample(sample, expected) ||
                prior != null && (sample.videoNanos - prior.videoNanos !in 1..MAX_SAMPLE_GAP_NANOS ||
                    abs(sample.placement.centerX - prior.placement.centerX) > .06f ||
                    abs(sample.placement.centerY - prior.placement.centerY) > .06f ||
                    abs(sample.placement.width - prior.placement.width) > prior.placement.width * .12f)) return null
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            ReplayFastMoveHpVisual.Frame(at, sample.state(), sample.placement)
        }
        val onset = frames[impactIndex].at
        if (!supportsRecipient(frames.first().at, frames.last().at)) return null
        if (beforeHpArticleId != null && !corroboratesPaint(
                row(beforeHpArticleId), tick.beforeFraction, samples.first(),
                (onset - MAX_HP_CORROBORATION_NANOS)..minOf(onset, receipt), onset, supportsRecipient,
            )) return null
        if (afterHpArticleId != null && !corroboratesPaint(
                row(afterHpArticleId), tick.afterFraction, impactSample,
                onset..(onset + MAX_HP_CORROBORATION_NANOS), onset, supportsRecipient,
            )) return null
        val resumedFrames = resumedFrames(clock, tick.afterFraction, frames.last().at, supportsChargePaint)
            .takeIf { it.isNotEmpty() && supportsRecipient(onset, it.last().at) }
        val displayFrames = if (resumedFrames == null) frames else {
            // Glare obscures the trail and rails. Hold the already supported
            // living level through that interval and resume measured paint at
            // the next whole frame. The hold is display only.
            val last = frames.last()
            frames + ReplayFastMoveHpVisual.Frame(last.at + 1L,
                last.hp.copy(damageTrailFraction = null, borderPulse = false), last.placement) + resumedFrames
        }
        return ReplayFastMoveHpVisual(receivingSide, receipt, displayFrames)
    }

    private fun Paint.validPaintSample(sample: ReplayFastMoveHpVisualReview.Sample, expected: Float): Boolean {
        val width = sample.placement.width * sourceWidth
        val height = sample.placement.height * sourceHeight
        return sample.placement.isComplete() && width >= height * 6 &&
            sample.interiorColumns >= 40 && width - sample.interiorColumns in 2f..12f &&
            sample.liveColumns in 1..sample.interiorColumns &&
            sample.orangeColumns in 0..(sample.interiorColumns - sample.liveColumns) &&
            sample.fillColor in setOf("GREEN", "YELLOW", "RED") &&
            abs(sample.liveColumns - expected * sample.interiorColumns) <= MAX_PAINT_ERROR_COLUMNS
    }

    private fun Paint.resumedFrames(
        clock: ReplayCalibratedVideoClock,
        expected: Float,
        lastPaintAt: Long,
        supportsChargePaint: (String, LongRange) -> Boolean,
    ): List<ReplayFastMoveHpVisual.Frame> {
        val continuation = resumed ?: return emptyList()
        val samples = continuation.samples.takeIf { it.size in 2..32 } ?: return emptyList()
        if (samples.last().videoNanos - firstLossVideoNanos !in 0..MAX_PAINT_DURATION_NANOS) return emptyList()
        val resumedFrames = samples.mapIndexed { index, sample ->
            val previous = samples.getOrNull(index - 1)
            if (!validPaintSample(sample, expected) || previous != null &&
                (sample.videoNanos - previous.videoNanos !in 1..70_000_000L ||
                    abs(sample.placement.centerX - previous.placement.centerX) > .18f ||
                    abs(sample.placement.centerY - previous.placement.centerY) > .06f ||
                    abs(sample.placement.width - previous.placement.width) > previous.placement.width * .12f)) return emptyList()
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return emptyList()
            ReplayFastMoveHpVisual.Frame(at, sample.state(), sample.placement)
        }
        return resumedFrames.takeIf { it.first().at - lastPaintAt in 2..450_000_000L &&
            supportsChargePaint(continuation.chargeArticleId, it.first().at..it.last().at) }.orEmpty()
    }

    private fun corroboratesPaint(
        row: ArchivedRealityArticle?,
        expected: Float,
        sample: ReplayFastMoveHpVisualReview.Sample,
        validClock: LongRange,
        onset: Long,
        supportsRecipient: (Long, Long) -> Boolean,
    ): Boolean {
        val hp = row?.payload as? ArchivedActiveHpBarMeasured ?: return false
        val at = row.monotonicTimeNanos ?: return false
        val sourceWidth = hp.sourceWidth?.takeIf { it > 0 } ?: return false
        val sourceHeight = hp.sourceHeight?.takeIf { it > 0 } ?: return false
        return row.sourceId == "${receivingSide}_ACTIVE_HP_BAR_WITNESS" && hp.side == receivingSide &&
            row.confidence?.let { it in .8f..1f } == true && at in validClock && hp.filledFraction in Float.MIN_VALUE..1f &&
            abs(hp.filledFraction - expected) * sample.interiorColumns <= MAX_PAINT_ERROR_COLUMNS &&
            hp.barLeft in 0 until hp.barRight && hp.barRight <= sourceWidth &&
            hp.barTop in 0 until hp.barBottom && hp.barBottom <= sourceHeight &&
            hp.barRight - hp.barLeft >= (hp.barBottom - hp.barTop) * 6 &&
            abs((hp.barRight - hp.barLeft).toFloat() / sourceWidth - sample.placement.width) <= sample.placement.width * .12f &&
            abs((hp.barRight + hp.barLeft) / (2f * sourceWidth) - sample.placement.centerX) <= .06f &&
            supportsRecipient(minOf(at, onset), maxOf(at, onset))
    }

    private fun sourceDamage(
        article: ArchivedRealityArticle,
        damage: ArchivedRealityArticle,
        attackingSide: String,
        damagedSide: String,
    ): ArchivedActiveHpBarDamageTickMeasured? {
        val use = article.payload as? ArchivedFastMoveUseObserved ?: return null
        val tick = damage.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return null
        return tick.takeIf {
            article.articleId == useArticleId && damage.articleId == damageArticleId && article.matchId == damage.matchId &&
                article.sourceId == "FAST_MOVE_USE_INTERPRETER" && use.attackingSide == attackingSide &&
                use.damagedSide == damagedSide && "HP_DAMAGE_TICK" in use.evidenceKinds &&
                damageArticleId in article.predecessorIds + article.evidenceReferences.orEmpty() &&
                article.monotonicTimeNanos != null && article.monotonicTimeNanos == damage.monotonicTimeNanos &&
                damage.sourceId == "${damagedSide}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS" && tick.damagedSide == damagedSide &&
                article.confidence?.let { it in .7f..1f } == true && damage.confidence?.let { it in .7f..1f } == true &&
                tick.beforeFraction in Float.MIN_VALUE..1f && tick.afterFraction in Float.MIN_VALUE..<tick.beforeFraction &&
                abs(tick.beforeFraction - tick.afterFraction - tick.lostFraction) <= .001f
        }
    }

    private fun validReview(): Boolean = (side == "PLAYER" || side == "OPPONENT") &&
        attacker.isNotBlank() && recipient.isNotBlank() && move.isNotBlank() && useArticleId.isNotBlank() &&
        damageArticleId.isNotBlank() && useArticleId != damageArticleId && lastBeforeLossVideoNanos >= 0 &&
        firstLossVideoNanos - lastBeforeLossVideoNanos in 1..MAX_SAMPLE_GAP_NANOS

    private fun nameMatches(appearance: PairedFastMoveAppearance, expected: String): Boolean {
        val seen = appearance.speciesName
        return seen.equals(expected, true) || (appearance.speciesId > 0 &&
            ('(' !in seen || '(' !in expected) && TeamRosterSpeciesAttributor.speciesKey(seen) ==
            TeamRosterSpeciesAttributor.speciesKey(expected))
    }

    private companion object {
        const val MAX_RECEIPT_DELAY_NANOS = 900_000_000L
        const val MAX_PAIR_RESIDUAL_NANOS = 750_000_000L
        const val MAX_SAMPLE_GAP_NANOS = 250_000_000L
        const val MAX_PAINT_DURATION_NANOS = 1_500_000_000L
        const val MAX_HP_CORROBORATION_NANOS = 12_000_000_000L
        const val MAX_PAINT_ERROR_COLUMNS = 3f
    }
}

internal data class ReplayFastMoveReception(
    val visualImpactAtNanos: Long,
    val lastBeforeLossAtNanos: Long,
    val impactRangeNanos: LongRange,
    val receiptAtNanos: Long,
    val hp: ReplayFastMoveHpVisual?,
)
