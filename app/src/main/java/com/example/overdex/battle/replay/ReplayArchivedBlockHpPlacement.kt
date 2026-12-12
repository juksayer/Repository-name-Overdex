package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.observation.ChargedImpactHpWatchPolicy
import kotlin.math.abs

/** Places a bar already seen by the archive when a same-frame Blocked callout identifies the recipient. */
internal object ReplayArchivedBlockHpPlacements {
    data class Exchange(
        val side: String,
        val shieldFrames: List<ArchivedRealityArticle>,
        val localCalloutFrames: List<ArchivedRealityArticle>,
    )

    data class Placement(
        val side: String,
        val frames: LongRange,
        val releasedAt: Long,
        val confirmedAt: Long,
        val calloutFrames: LongRange,
        val track: ReplayReviewedHpTrack,
        val earlierHp: ReplayHpState?,
    ) {
        fun at(cursor: Long) = track.placementAt(cursor, bridgeStableGeometry = true)
        fun hpAt(cursor: Long) = earlierHp.takeIf { cursor < confirmedAt }
    }

    fun resolve(
        rows: List<ArchivedRealityArticle>,
        appearanceAt: (String, Long) -> Long,
        exchangeFor: (ReplayVisibleShield.OutcomeShieldEvidence, Long) -> Exchange?,
    ): List<Placement> {
        if (rows.none { it.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                (it.payload as? ArchivedRawText)?.value == "BLOCKED!" }) return emptyList()
        val proofs = ReplayVisibleShield.outcomeShieldEvidence(rows)
        if (proofs.isEmpty()) return emptyList()

        val byId = rows.associateBy { it.articleId }
        val proofTimes = proofs.values.mapTo(hashSetOf()) { it.block.monotonicTimeNanos }
        val barsByTime = rows.filter {
            it.monotonicTimeNanos in proofTimes &&
                (it.payload is ArchivedCompleteHpBarObserved || it.payload is ArchivedActiveHpBarMeasured)
        }.groupBy { it.monotonicTimeNanos }
        return proofs.mapNotNull { (id, proof) ->
            val at = proof.block.monotonicTimeNanos ?: return@mapNotNull null
            val releaseAt = proof.charge.monotonicTimeNanos ?: return@mapNotNull null
            val end = at + HOLD_NANOS
            val exchange = exchangeFor(proof, end) ?: return@mapNotNull null
            val side = exchange.side
            val image = byId[id]?.payload as? ArchivedCropCaptured ?: return@mapNotNull null
            val frame = barsByTime[at].orEmpty().filter { it.matchId == proof.block.matchId }
            val measurement = frame.singleOrNull { it.sourceId == "CHARGED_IMPACT_${side}_HP_BAR_FRAME_WITNESS" }
                ?: return@mapNotNull null
            val outline = frame.singleOrNull { it.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" }
                ?: return@mapNotNull null
            val active = measurement.payload as? ArchivedActiveHpBarMeasured ?: return@mapNotNull null
            val whole = outline.payload as? ArchivedCompleteHpBarObserved ?: return@mapNotNull null
            val cueIds = measurement.evidenceReferences.orEmpty()
            if (active.side != side || !ReplaySliverExchange.whole(whole, side) ||
                !sameOutline(active, whole) || !supportedLivingOutline(active, whole) ||
                whole.appearanceStartedAtNanos?.let { it > at || appearanceAt(side, it) != appearanceAt(side, at) } == true ||
                measurement.confidence?.let { it in .85f..1f } != true ||
                outline.confidence?.let { it in .85f..1f } != true ||
                outline.evidenceReferences.orEmpty().none { it in cueIds && byId[it]?.let { cue ->
                    cue.matchId == proof.block.matchId && cue.monotonicTimeNanos?.let { cueAt ->
                        cueAt <= releaseAt && at - cueAt in 0..ChargedImpactHpWatchPolicy.MAX_PHASE_NANOS
                    } == true && (isReplayPlayerChargeCue(cue) || isReplayAttackIncomingCue(cue) ||
                        (cue.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && (cue.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop"))
                } == true } ||
                !calloutAboveBar(proof.block, image, whole)) return@mapNotNull null
            val placement = whole.placement() ?: return@mapNotNull null
            val confirmed = ReplayReviewedHpTrack.Sample(at, placement)
            val earlier = earlierShieldSample(rows, outline, whole, active, exchange.shieldFrames, appearanceAt)
            // A second positive image can bridge the word between the two
            // source observations. The shield itself cannot date the word.
            val calloutStart = exchange.localCalloutFrames.mapNotNull { source ->
                val crop = source.payload as? ArchivedCropCaptured ?: return@mapNotNull null
                source.monotonicTimeNanos?.takeIf { stamp ->
                    earlier != null && stamp in earlier.atNanos..at && crop.contains(whole)
                }
            }.minOrNull() ?: at
            val hp = earlier?.let {
                ReplayHpState(filledFraction = active.filledFraction, estimatedBetweenMeasurements = true,
                    reviewedFillColor = active.fillColor)
            }
            Placement(side, (earlier?.atNanos ?: at) until end, releaseAt, at, calloutStart until end,
                ReplayReviewedHpTrack(listOfNotNull(earlier, confirmed), emptyList()), hp)
        }.distinct()
    }

    private fun earlierShieldSample(
        rows: List<ArchivedRealityArticle>,
        confirmedRow: ArchivedRealityArticle,
        confirmed: ArchivedCompleteHpBarObserved,
        hp: ArchivedActiveHpBarMeasured,
        shieldFrames: List<ArchivedRealityArticle>,
        appearanceAt: (String, Long) -> Long,
    ): ReplayReviewedHpTrack.Sample? {
        val at = confirmedRow.monotonicTimeNanos ?: return null
        val panels = shieldFrames.filter { source ->
            val crop = source.payload as? ArchivedCropCaptured ?: return@filter false
            source.matchId == confirmedRow.matchId && source.monotonicTimeNanos?.let { it < at } == true &&
                crop.contains(confirmed)
        }.mapNotNull { it.monotonicTimeNanos }.distinct()
        if (panels.size < 2) return null
        val side = confirmed.side
        val recent = rows.filter { row -> row.matchId == confirmedRow.matchId &&
            row.monotonicTimeNanos?.let { at - it in 1..MAX_STABLE_BRIDGE_NANOS } == true }
        val profiles = recent.filter { row -> row.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" }
        val reference = confirmedRow.evidenceReferences.orEmpty()
        val candidate = profiles.singleOrNull { row ->
            val from = requireNotNull(row.monotonicTimeNanos)
            val outline = row.payload as? ArchivedCompleteHpBarObserved ?: return@singleOrNull false
            row.confidence?.let { it in .85f..1f } == true && panels.any { it <= from } && panels.any { it >= from } &&
                row.evidenceReferences.orEmpty().any(reference::contains) &&
                ReplaySliverExchange.whole(outline, side) && outline.status == "LIVE_COLOR" &&
                outline.liveColumns == confirmed.liveColumns && outline.damageColumns <= 2 &&
                (outline.unmaskedUncertainColumns ?: Int.MAX_VALUE) <= outline.interiorColumns / 5 &&
                outline.sourceWidth == confirmed.sourceWidth && outline.sourceHeight == confirmed.sourceHeight &&
                outline.appearanceStartedAtNanos?.let { it <= from && appearanceAt(side, it) == appearanceAt(side, at) } != false &&
                abs(outline.barLeft - confirmed.barLeft) <= 2 && abs(outline.barRight - confirmed.barRight) <= 2 &&
                abs(outline.barTop - confirmed.barTop) <= 3 && abs(outline.barBottom - confirmed.barBottom) <= 3
        } ?: return null
        val from = requireNotNull(candidate.monotonicTimeNanos)
        if (appearanceAt(side, from) != appearanceAt(side, at) ||
            profiles.any { it != candidate && it.monotonicTimeNanos in from until at } ||
            recent.any { row -> row.monotonicTimeNanos in from until at && when (val payload = row.payload) {
                is ArchivedActiveHpBarDamageTickMeasured -> payload.damagedSide == side
                is ArchivedActiveHpBarMeasured -> payload.side == side &&
                    abs(payload.filledFraction - hp.filledFraction) * confirmed.interiorColumns > 3f
                else -> false
            } }) return null
        val placement = (candidate.payload as ArchivedCompleteHpBarObserved).placement() ?: return null
        return ReplayReviewedHpTrack.Sample(from, placement)
    }

    private fun ArchivedCompleteHpBarObserved.placement(): ReplayReviewedHpPlacement? {
        val width = sourceWidth.toFloat()
        val height = sourceHeight.toFloat()
        return ReplayReviewedHpPlacement(
            (barLeft + barRight) / (2 * width), (barTop + barBottom) / (2 * height),
            (barRight - barLeft) / width, (barBottom - barTop) / height,
        ).takeIf(ReplayReviewedHpPlacement::isComplete)
    }

    private fun sameOutline(active: ArchivedActiveHpBarMeasured, whole: ArchivedCompleteHpBarObserved): Boolean =
        active.sourceWidth == whole.sourceWidth && active.sourceHeight == whole.sourceHeight &&
            active.barLeft == whole.barLeft && active.barRight == whole.barRight &&
            abs(active.barTop - whole.barTop) <= 1 && abs(active.barBottom - whole.barBottom) <= 1

    private fun supportedLivingOutline(active: ArchivedActiveHpBarMeasured, whole: ArchivedCompleteHpBarObserved): Boolean =
        whole.status == "LIVE_COLOR" && whole.liveColumns > 0 && whole.damageColumns == 0 &&
            (whole.unmaskedUncertainColumns ?: Int.MAX_VALUE) <= 3 &&
            active.filledFraction in Float.MIN_VALUE..1f &&
            abs(active.filledFraction * whole.interiorColumns - whole.liveColumns) <= 3f

    private fun calloutAboveBar(
        block: ArchivedRealityArticle,
        crop: ArchivedCropCaptured,
        bar: ArchivedCompleteHpBarObserved,
    ): Boolean {
        val word = (block.payload as? ArchivedRawText)?.ocr?.words?.singleOrNull()?.bounds ?: return false
        val barHeight = bar.barBottom - bar.barTop
        val barWidth = bar.barRight - bar.barLeft
        val wordCenterX = crop.cropLeft + (word.left + word.right) / 2f
        val wordBottom = crop.cropTop + word.bottom
        return crop.contains(bar) &&
            (bar.barTop - wordBottom) in 0f..barHeight.toFloat() &&
            abs(wordCenterX - (bar.barLeft + bar.barRight) / 2f) <= barWidth * .12f
    }

    private fun ArchivedCropCaptured.contains(bar: ArchivedCompleteHpBarObserved): Boolean =
        bar.sourceWidth == sourceWidth && bar.sourceHeight == sourceHeight &&
            bar.barLeft >= cropLeft && bar.barRight <= cropRight && bar.barTop >= cropTop && bar.barBottom <= cropBottom

    private const val HOLD_NANOS = 45_000_000L
    private const val MAX_STABLE_BRIDGE_NANOS = 800_000_000L
}
