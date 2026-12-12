package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Complete outlines and settled fill visible when a bar returns during a charge camera handoff. */
@Serializable
data class ReplayChargeHpReturnReview(
    val measurementArticleId: String,
    val completeBarArticleId: String,
    val liveColumns: Int,
    val interiorColumns: Int,
    val fillColor: String,
    val placements: List<ReplayHpPlacementReview.Sample>,
) {
    internal fun resolve(
        side: String,
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        hidden: List<LongRange>,
        row: (String) -> ArchivedRealityArticle?,
    ): ReplayChargeHpReturn? {
        if (interiorColumns !in 32..4096 || liveColumns !in 1..interiorColumns ||
            fillColor !in setOf("GREEN", "YELLOW", "RED")) return null
        val first = clock.nativeVideoToArchiveNanos(placements.firstOrNull()?.videoNanos ?: return null) ?: return null
        val last = clock.nativeVideoToArchiveNanos(placements.last().videoNanos) ?: return null
        if (first !in start..end || last !in first..end || hidden.none { it.last + 1 == first } ||
            hidden.any { it.first in first..last }) return null

        val measurement = row(measurementArticleId) ?: return null
        val complete = row(completeBarArticleId) ?: return null
        val measured = measurement.payload as? ArchivedActiveHpBarMeasured ?: return null
        val whole = complete.payload as? ArchivedCompleteHpBarObserved ?: return null
        val at = measurement.monotonicTimeNanos ?: return null
        // Older opponent capture did not always record its appearance clock. The model still
        // requires a single supported opponent appearance through the whole track and the read.
        val appearanceFits = whole.appearanceStartedAtNanos?.let { it <= first } ?: (side == "OPPONENT")
        if (measurement.sourceId != "${side}_ACTIVE_HP_BAR_WITNESS" ||
            complete.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" ||
            measured.side != side || whole.side != side || measurement.matchId != complete.matchId ||
            complete.monotonicTimeNanos != at || at !in first..end || at - last > MAX_SOURCE_DELAY_NANOS ||
            (measurement.confidence ?: 0f) < .85f || (complete.confidence ?: 0f) < .85f ||
            whole.status != "LIVE_COLOR" || !appearanceFits || whole.damageColumns != 0 ||
            whole.interiorColumns <= 0 || whole.liveColumns !in 1..whole.interiorColumns ||
            measured.sourceWidth != whole.sourceWidth || measured.sourceHeight != whole.sourceHeight ||
            whole.sourceWidth <= 0 || whole.sourceHeight <= 0 ||
            measured.barLeft != whole.barLeft || measured.barRight != whole.barRight ||
            abs(measured.barTop - whole.barTop) > 1 || abs(measured.barBottom - whole.barBottom) > 1 ||
            measured.fillColor?.let { it != fillColor } == true) return null

        val fraction = liveColumns.toFloat() / interiorColumns
        // The native video and the saved detector have different pixel grids.
        val tolerance = 3f / minOf(interiorColumns, whole.interiorColumns)
        val width = (whole.barRight - whole.barLeft).toFloat() / whole.sourceWidth
        val height = (whole.barBottom - whole.barTop).toFloat() / whole.sourceHeight
        if (measured.filledFraction !in 0f..1f || abs(measured.filledFraction - fraction) > tolerance ||
            abs(whole.liveColumns.toFloat() / whole.interiorColumns - fraction) > tolerance ||
            placements.any { abs(it.placement.width - width) > .035f || abs(it.placement.height - height) > .012f }) return null

        val track = ReplayHpPlacementReview.resolve(placements, clock, first, last, hidden) ?: return null
        val cleared = hidden.firstOrNull { it.first > last }?.first ?: Long.MAX_VALUE
        return ReplayChargeHpReturn(first until minOf(cleared, end + 1, last + MAX_FRAME_HOLD_NANOS), at, track,
            ReplayHpState(filledFraction = fraction, estimatedBetweenMeasurements = true, reviewedFillColor = fillColor))
    }

    private companion object {
        const val MAX_SOURCE_DELAY_NANOS = 750_000_000L
        const val MAX_FRAME_HOLD_NANOS = 45_000_000L
    }
}

/** Paint alone. Neither the source-timed width nor geometry contributes a settled tick or survival evidence. */
internal data class ReplayChargeHpReturn(
    val frames: LongRange,
    val measurementAtNanos: Long,
    val track: ReplayReviewedHpTrack,
    val hp: ReplayHpState,
)
