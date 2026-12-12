package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** The complete bar's center and dimensions as fractions of the source viewport. */
@Serializable
data class ReplayReviewedHpPlacement(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
) {
    internal fun isComplete(): Boolean =
        width in 0.08f..0.60f && height in 0.002f..0.08f &&
            centerX in (width / 2)..(1f - width / 2) &&
            centerY in (height / 2)..(1f - height / 2)

    internal fun toward(other: ReplayReviewedHpPlacement, fraction: Float) = ReplayReviewedHpPlacement(
        centerX + (other.centerX - centerX) * fraction,
        centerY + (other.centerY - centerY) * fraction,
        width + (other.width - width) * fraction,
        height + (other.height - height) * fraction,
    )
}

object ReplayHpPlacementReview {
    @Serializable
    data class Sample(val videoNanos: Long, val placement: ReplayReviewedHpPlacement)

    internal fun resolve(
        samples: List<Sample>?,
        clock: ReplayCalibratedVideoClock,
        startAt: Long,
        endAt: Long,
        hidden: List<LongRange>?,
    ): ReplayReviewedHpTrack? {
        if (samples == null || samples.size !in 2..360 || hidden == null) return null
        var previous = startAt - 1
        val mapped = samples.map { sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            if (at <= previous || at > endAt || hidden.any { at in it } ||
                !sample.placement.isComplete()
            ) return null
            previous = at
            ReplayReviewedHpTrack.Sample(at, sample.placement)
        }
        return ReplayReviewedHpTrack(mapped, hidden)
    }
}

/** Presentation-only geometry. It never supplies HP, damage or survival evidence. */
internal class ReplayReviewedHpTrack(
    private val samples: List<Sample>,
    private val hidden: List<LongRange>,
) {
    internal data class Sample(val atNanos: Long, val placement: ReplayReviewedHpPlacement)

    fun placementAt(
        cursor: Long,
        bridgeStableGeometry: Boolean = false,
        maxAdjacentGapNanos: Long = MAX_INTERPOLATION_NANOS,
    ): ReplayReviewedHpPlacement? {
        val found = samples.binarySearchBy(cursor, selector = Sample::atNanos)
        if (found >= 0) return samples[found].placement
        val previousIndex = -found - 2
        val before = samples.getOrNull(previousIndex) ?: return null
        if (hidden.any { before.atNanos < it.first && it.first <= cursor }) return null
        val after = samples.getOrNull(previousIndex + 1)
        if (after != null && (after.atNanos - before.atNanos <= maxAdjacentGapNanos ||
                bridgeStableGeometry && stableAcross(before, after)) &&
            hidden.none { it.first in before.atNanos..after.atNanos }
        ) {
            val fraction = (cursor - before.atNanos).toFloat() / (after.atNanos - before.atNanos)
            return before.placement.toward(after.placement, fraction)
        }
        return before.placement.takeIf { cursor - before.atNanos <= MAX_HOLD_NANOS }
    }

    // Matching complete outlines can locate a stationary bar through a short
    // obstruction. This interpolates placement only, with no HP observation.
    private fun stableAcross(before: Sample, after: Sample): Boolean {
        if (after.atNanos - before.atNanos > 800_000_000L) return false
        val start = before.placement
        val end = after.placement
        return kotlin.math.abs(start.centerX - end.centerX) <= .006f &&
            kotlin.math.abs(start.centerY - end.centerY) <= .003f &&
            kotlin.math.abs(start.width - end.width) <= .009f &&
            kotlin.math.abs(start.height - end.height) <= .003f
    }

    private companion object {
        const val MAX_INTERPOLATION_NANOS = 90_000_000L
        const val MAX_HOLD_NANOS = 45_000_000L
    }
}
