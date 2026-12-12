package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Source-frame appearance of the surviving recipient's HP during one accepted hit. */
@Serializable
data class ReplayFastMoveHpVisualReview(
    val damageArticleId: String,
    val completeBarArticleId: String,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val samples: List<Sample>,
) {
    @Serializable
    data class Sample(
        val videoNanos: Long,
        val placement: ReplayReviewedHpPlacement,
        val interiorColumns: Int,
        val liveColumns: Int,
        val orangeColumns: Int,
        val fillColor: String,
        val amberBorder: Boolean = false,
    ) {
        val liveFraction get() = liveColumns.toFloat() / interiorColumns

        internal fun state() = ReplayHpState(
            filledFraction = liveFraction,
            damageTrailFraction = orangeColumns.takeIf { it > 0 }?.let { (liveColumns + it).toFloat() / interiorColumns },
            borderPulse = amberBorder,
            estimatedBetweenMeasurements = true,
            reviewedFillColor = fillColor,
        )
    }

    internal fun resolve(
        effect: ReplayFastMoveEffectReview,
        clock: ReplayCalibratedVideoClock,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayFastMoveHpVisual? {
        if (sourceWidth !in 240..4320 || sourceHeight !in 320..8640 || samples.size !in 3..90) return null
        val useRow = row(effect.useArticleId) ?: return null
        val use = useRow.payload as? ArchivedFastMoveUseObserved ?: return null
        val hitRow = row(damageArticleId) ?: return null
        val tick = hitRow.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return null
        val side = use.damagedSide
        val hit = hitRow.monotonicTimeNanos ?: return null
        if (useRow.sourceId != "FAST_MOVE_USE_INTERPRETER" || use.attackingSide != effect.side ||
            use.attackerSpeciesName?.equals(effect.attacker, true) != true ||
            side !in setOf("PLAYER", "OPPONENT") || side == effect.side ||
            hitRow.sourceId != "${side}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS" || tick.damagedSide != side ||
            hitRow.confidence?.let { it in .8f..1f } != true || useRow.monotonicTimeNanos != hit ||
            damageArticleId !in useRow.predecessorIds + useRow.evidenceReferences.orEmpty() ||
            tick.afterFraction <= 0f || tick.afterFraction >= tick.beforeFraction || tick.beforeFraction > 1f) return null
        val profileRow = row(completeBarArticleId) ?: return null
        val profile = profileRow.payload as? ArchivedCompleteHpBarObserved ?: return null
        if (profileRow.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" || profileRow.monotonicTimeNanos != hit ||
            profileRow.confidence?.let { it in .8f..1f } != true || profile.status != "LIVE_COLOR" ||
            !ReplaySliverExchange.whole(profile, side) || profile.backgroundMaskedColumns != 0 ||
            profile.liveColumns <= 0 || profile.damageColumns <= 0) return null
        // The retained profile can contain marginal pixels. The accepted tick
        // and whole source visuals must agree within its measured color bounds.
        val uncertain = profile.unmaskedUncertainColumns ?: return null
        if (uncertain !in 0..minOf(profile.interiorColumns / 10,
                profile.interiorColumns - profile.liveColumns - profile.damageColumns) ||
            tick.afterFraction * profile.interiorColumns !in
                (profile.liveColumns - 2f)..(profile.liveColumns + uncertain + 2f) ||
            tick.beforeFraction * profile.interiorColumns !in
                (profile.liveColumns + profile.damageColumns - 2f)..(profile.liveColumns + profile.damageColumns + uncertain + 2f)) return null

        val contact = clock.nativeVideoToArchiveNanos(effect.reachesRecipientVideoNanos) ?: return null
        val expectedWidth = (profile.barRight - profile.barLeft).toFloat() / profile.sourceWidth
        val expectedCenter = (profile.barLeft + profile.barRight) / (2f * profile.sourceWidth)
        var previous = contact - 1
        val frames = samples.mapIndexed { index, sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            if (at <= previous || (index > 0 && at - previous > MAX_FRAME_GAP_NANOS) ||
                !validSample(sample, expectedCenter, expectedWidth) ||
                abs(sample.liveFraction - if (index == 0) tick.beforeFraction else tick.afterFraction) *
                    sample.interiorColumns > MAX_FILL_DIFFERENCE_COLUMNS) return null
            previous = at
            ReplayFastMoveHpVisual.Frame(at, sample.state())
        }
        val firstOrange = frames[1].at
        if (firstOrange > hit || hit - firstOrange > MAX_REVIEW_LEAD_NANOS ||
            frames.last().at - firstOrange > MAX_TRAIL_DURATION_NANOS ||
            samples.first().orangeColumns != 0 || samples.last().orangeColumns != 0 ||
            samples.subList(1, samples.lastIndex).any { it.orangeColumns <= 0 } ||
            abs((samples[1].liveColumns + samples[1].orangeColumns).toFloat() -
                tick.beforeFraction * samples[1].interiorColumns) > MAX_FILL_DIFFERENCE_COLUMNS) return null
        return ReplayFastMoveHpVisual(side, hit, frames)
    }

    /** A verified peer tick constrains color widths when the retained local frame has ambiguous pixels. */
    internal fun resolvePaired(
        effect: ReplayFastMoveEffectReview,
        clock: ReplayCalibratedVideoClock,
        peerDamage: ArchivedRealityArticle,
        mappedReceipt: Long,
        pairTolerance: Long,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayFastMoveHpVisual? {
        val tick = peerDamage.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return null
        val side = if (effect.side == "PLAYER") "OPPONENT" else "PLAYER"
        if (peerDamage.articleId != damageArticleId || tick.damagedSide != effect.side ||
            tick.afterFraction <= 0f || tick.afterFraction >= tick.beforeFraction || tick.beforeFraction > 1f ||
            sourceWidth !in 240..4320 || sourceHeight !in 320..8640 || samples.size !in 3..90) return null

        val profileRow = row(completeBarArticleId) ?: return null
        val profile = profileRow.payload as? ArchivedCompleteHpBarObserved ?: return null
        val profileAt = profileRow.monotonicTimeNanos ?: return null
        val onset = clock.nativeVideoToArchiveRangeNanos(samples[1].videoNanos) ?: return null
        val contact = clock.nativeVideoToArchiveNanos(effect.reachesRecipientVideoNanos) ?: return null
        val width = (profile.barRight - profile.barLeft).toFloat() / profile.sourceWidth
        val center = (profile.barLeft + profile.barRight) / (2f * profile.sourceWidth)
        val uncertain = profile.unmaskedUncertainColumns ?: return null
        if (profileRow.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" ||
            profileRow.confidence?.let { it in .8f..1f } != true || profile.status != "LIVE_COLOR" ||
            !ReplaySliverExchange.whole(profile, side) || profile.backgroundMaskedColumns != 0 ||
            profile.liveColumns <= 0 || profile.damageColumns <= 0 ||
            uncertain !in 0..(profile.interiorColumns - profile.liveColumns - profile.damageColumns) ||
            tick.afterFraction * profile.interiorColumns !in (profile.liveColumns - 2f)..(profile.liveColumns + uncertain + 2f) ||
            tick.beforeFraction * profile.interiorColumns !in
                (profile.liveColumns + profile.damageColumns - 2f)..(profile.liveColumns + profile.damageColumns + uncertain + 2f) ||
            profileAt !in onset.first..(onset.last + MAX_FRAME_GAP_NANOS) ||
            mappedReceipt !in (onset.first - pairTolerance)..(onset.last + pairTolerance)) return null

        var previous = contact - 1
        val frames = samples.mapIndexed { index, sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            val prior = samples.getOrNull(index - 1)
            val centerForSample = if (index <= 1 || at <= profileAt) center else requireNotNull(prior).placement.centerX
            val expected = if (index == 0) tick.beforeFraction else tick.afterFraction
            if (at <= previous || (index > 0 && at - previous > MAX_FRAME_GAP_NANOS) ||
                !validSample(sample, centerForSample, width, if (index <= 1 || at <= profileAt) .04f else .10f) ||
                abs(sample.liveFraction - expected) * sample.interiorColumns > MAX_FILL_DIFFERENCE_COLUMNS ||
                (prior != null && abs(sample.placement.centerY - prior.placement.centerY) > .03f)) return null
            previous = at
            ReplayFastMoveHpVisual.Frame(at, sample.state(), sample.placement)
        }
        if (frames.last().at - frames[1].at > MAX_TRAIL_DURATION_NANOS ||
            samples.first().orangeColumns != 0 || samples.last().orangeColumns != 0 ||
            samples.subList(1, samples.lastIndex).any { it.orangeColumns <= 0 } ||
            abs((samples[1].liveColumns + samples[1].orangeColumns).toFloat() -
                tick.beforeFraction * samples[1].interiorColumns) > MAX_FILL_DIFFERENCE_COLUMNS) return null
        return ReplayFastMoveHpVisual(side, mappedReceipt, frames)
    }

    private fun validSample(sample: Sample, expectedCenter: Float, expectedWidth: Float, centerTolerance: Float = .04f): Boolean {
        val outsideWidth = sample.placement.width * sourceWidth
        val outsideHeight = sample.placement.height * sourceHeight
        return sample.placement.isComplete() && outsideWidth >= outsideHeight * 6 &&
            abs(sample.placement.centerX - expectedCenter) <= centerTolerance &&
            abs(sample.placement.width - expectedWidth) <= expectedWidth * .12f &&
            sample.interiorColumns >= 40 && outsideWidth - sample.interiorColumns in 2f..12f &&
            sample.liveColumns in 1..sample.interiorColumns &&
            sample.orangeColumns in 0..(sample.interiorColumns - sample.liveColumns) &&
            sample.fillColor in setOf("GREEN", "YELLOW", "RED")
    }

    private companion object {
        const val MAX_FRAME_GAP_NANOS = 100_000_000L
        const val MAX_REVIEW_LEAD_NANOS = 900_000_000L
        const val MAX_TRAIL_DURATION_NANOS = 1_500_000_000L
        const val MAX_FILL_DIFFERENCE_COLUMNS = 3f
    }
}

internal data class ReplayFastMoveHpVisual(
    val side: String,
    val receiptAtNanos: Long,
    val frames: List<Frame>,
) {
    internal data class Frame(val at: Long, val hp: ReplayHpState, val placement: ReplayReviewedHpPlacement? = null)

    val firstAtNanos get() = frames.first().at
    val neutralPlacement get() = frames.first().placement
    val firstDamageAtNanos get() = frames[1].at
    val lastAtNanos get() = frames.last().at

    fun displayEnd(cycle: ReplayFastMoveCycle) = maxOf(frames.last().at + 1,
        maxOf(receiptAtNanos, cycle.impactAtNanos) + ReplayHpTrack.DAMAGE_TRAIL_NANOS)

    fun frameAt(cursor: Long): Frame {
        val index = frames.binarySearchBy(cursor, selector = Frame::at)
        return frames[if (index >= 0) index else -index - 2]
    }
}
