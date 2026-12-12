package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Native frame times for entry light, independently of the ball and body poses. */
@Serializable
data class ReplaySendInMaterializationReview(
    val orb: Orb? = null,
    val halo: Halo? = null,
    val bloom: Bloom? = null,
) {
    @Serializable
    data class Orb(
        val startVideoNanos: Long,
        val solidVideoNanos: Long,
        val clearVideoNanos: Long,
        val reviewedCenter: ReplayReplacementScreenPoint? = null,
    )

    @Serializable
    data class Halo(
        val startVideoNanos: Long,
        val clearVideoNanos: Long,
        val reviewedCenter: ReplayReplacementScreenPoint? = null,
    )

    @Serializable
    data class Bloom(
        val startVideoNanos: Long,
        val smallVideoNanos: Long,
        val clearVideoNanos: Long,
        val peakVideoNanos: Long? = null,
        val reviewedCenter: ReplayReplacementScreenPoint? = null,
        val coreDiameters: List<CoreDiameter> = emptyList(),
    )

    @Serializable
    data class CoreDiameter(val videoNanos: Long, val diameter: Float)

    internal fun resolve(
        ballClear: Long,
        sprite: Long,
        settled: Long,
        toReplayTime: (Long) -> Long?,
    ): ReplaySendInMaterializationInterval? {
        val latestClear = settled + MAX_SETTLED_LIGHT_NANOS
        if (orb != null && (orb.startVideoNanos < ballClear || orb.solidVideoNanos < orb.startVideoNanos ||
                orb.clearVideoNanos <= orb.solidVideoNanos || orb.clearVideoNanos > sprite)) return null
        if (halo != null && (halo.startVideoNanos !in ballClear..sprite ||
                halo.clearVideoNanos <= halo.startVideoNanos || halo.clearVideoNanos > latestClear)) return null
        if (bloom != null) {
            val peak = bloom.peakVideoNanos ?: bloom.startVideoNanos
            if (bloom.startVideoNanos !in ballClear..settled || peak !in bloom.startVideoNanos..settled ||
                bloom.smallVideoNanos <= peak || bloom.clearVideoNanos <= bloom.smallVideoNanos ||
                bloom.clearVideoNanos > latestClear) return null
        }
        if (listOfNotNull(orb?.reviewedCenter, halo?.reviewedCenter, bloom?.reviewedCenter).any {
                it.x !in 0f..1f || it.y !in 0f..1f
            }) return null

        val phases = buildList {
            orb?.let {
                add(ReplaySendInLightInterval(ReplaySendInMaterializationPhase.UPPER_ORB,
                    toReplayTime(it.startVideoNanos) ?: return null, toReplayTime(it.clearVideoNanos) ?: return null,
                    toReplayTime(it.solidVideoNanos) ?: return null, reviewedCenter = it.reviewedCenter))
            }
            halo?.let {
                add(ReplaySendInLightInterval(ReplaySendInMaterializationPhase.BODY_HALO,
                    toReplayTime(it.startVideoNanos) ?: return null, toReplayTime(it.clearVideoNanos) ?: return null,
                    reviewedCenter = it.reviewedCenter))
            }
            bloom?.let {
                add(ReplaySendInLightInterval(ReplaySendInMaterializationPhase.FEET_BLOOM,
                    toReplayTime(it.startVideoNanos) ?: return null, toReplayTime(it.clearVideoNanos) ?: return null,
                    toReplayTime(it.smallVideoNanos) ?: return null,
                    it.peakVideoNanos?.let { peak -> toReplayTime(peak) ?: return null }, it.reviewedCenter,
                    it.resolveCoreDiameter(toReplayTime)))
            }
        }
        if (phases.isEmpty() || phases.any { !it.hasOrderedTimes() } ||
            phases.zipWithNext().any { (first, next) -> first.clear > next.start }) return null
        return ReplaySendInMaterializationInterval(phases)
    }

    private fun Bloom.resolveCoreDiameter(toReplayTime: (Long) -> Long?): ReplaySendInCoreDiameterTrack? {
        if (coreDiameters.size !in 2..40 || coreDiameters.first().videoNanos != startVideoNanos) return null
        val points = coreDiameters.map { sample ->
            if (sample.videoNanos !in startVideoNanos until clearVideoNanos || sample.diameter !in .01f..0.8f) return null
            (toReplayTime(sample.videoNanos) ?: return null) to sample.diameter
        }
        if (points.zipWithNext().any { (first, second) -> second.first - first.first !in 1..250_000_000L }) return null
        return ReplaySendInCoreDiameterTrack(points)
    }

    private companion object {
        const val MAX_SETTLED_LIGHT_NANOS = 1_200_000_000L
    }
}

enum class ReplaySendInMaterializationPhase { UPPER_ORB, BODY_HALO, FEET_BLOOM }

data class ReplaySendInMaterializationFrame(
    val phase: ReplaySendInMaterializationPhase,
    val progress: Float,
    val bloomGrowth: Float = 1f,
    /** Exact visual center in viewport fractions when independently measured. */
    val reviewedCenter: ReplayReplacementScreenPoint? = null,
    /** Bright white core diameter as a fraction of the viewport width. */
    val reviewedCoreDiameter: Float? = null,
)

class ReplaySendInMaterializationInterval internal constructor(private val phases: List<ReplaySendInLightInterval>) {
    internal fun at(cursor: Long): ReplaySendInMaterializationFrame? =
        phases.firstOrNull { cursor in it.start until it.clear }?.at(cursor)
}

internal data class ReplaySendInLightInterval(
    val phase: ReplaySendInMaterializationPhase,
    val start: Long,
    val clear: Long,
    val observedChange: Long = clear,
    val peak: Long? = null,
    val reviewedCenter: ReplayReplacementScreenPoint? = null,
    private val diameter: ReplaySendInCoreDiameterTrack? = null,
) {
    fun hasOrderedTimes() = when (phase) {
        ReplaySendInMaterializationPhase.UPPER_ORB -> observedChange in start until clear
        ReplaySendInMaterializationPhase.BODY_HALO -> start < clear
        ReplaySendInMaterializationPhase.FEET_BLOOM -> (peak ?: start) in start until observedChange && observedChange < clear
    }

    fun at(cursor: Long): ReplaySendInMaterializationFrame {
        fun progress(from: Long, to: Long) = if (from == to) 1f else
            ((cursor - from).coerceIn(0L, to - from).toDouble() / (to - from)).toFloat()
        if (phase != ReplaySendInMaterializationPhase.FEET_BLOOM) {
            return ReplaySendInMaterializationFrame(phase, progress(start, observedChange), reviewedCenter = reviewedCenter)
        }
        val largest = peak ?: start
        val growth = if (cursor < largest) progress(start, largest) else 1f
        val fade = if (cursor <= observedChange) .88f * progress(largest, observedChange)
        else .88f + .12f * progress(observedChange, clear)
        return ReplaySendInMaterializationFrame(phase, fade, growth, reviewedCenter, diameter?.at(cursor))
    }
}

internal class ReplaySendInCoreDiameterTrack(private val points: List<Pair<Long, Float>>) {
    fun at(cursor: Long): Float {
        val i = points.binarySearchBy(cursor) { it.first }
        if (i >= 0) return points[i].second
        val before = points.getOrNull(-i - 2) ?: return points.first().second
        val after = points.getOrNull(-i - 1) ?: return before.second
        val progress = (cursor - before.first).toFloat() / (after.first - before.first)
        return before.second + (after.second - before.second) * progress
    }
}
