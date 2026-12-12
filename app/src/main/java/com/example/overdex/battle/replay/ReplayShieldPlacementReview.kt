package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** The source video's visible plate envelope in viewport coordinates. */
@Serializable
data class ReplayReviewedShieldBounds(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
) {
    internal fun isValid() = centerX in 0f..1.5f && centerY in 0f..1f &&
        width in 0.10f..1.30f && height in 0.10f..1f &&
        centerX - width / 2 < 1f && centerX + width / 2 > 0f

    internal fun toward(other: ReplayReviewedShieldBounds, progress: Float) = ReplayReviewedShieldBounds(
        centerX + (other.centerX - centerX) * progress,
        centerY + (other.centerY - centerY) * progress,
        width + (other.width - width) * progress,
        height + (other.height - height) * progress,
    )
}

@Serializable
data class ReplayShieldPlacementReview(val videoNanos: Long, val bounds: ReplayReviewedShieldBounds)

internal class ReplayReviewedShieldTrack(private val samples: List<Pair<Long, ReplayReviewedShieldBounds>>) {
    fun at(cursor: Long): ReplayReviewedShieldBounds? {
        val first = samples.first()
        if (cursor < first.first) return null
        val index = samples.indexOfFirst { it.first > cursor }
        if (index < 0) return samples.last().second
        val before = samples[index - 1]
        val after = samples[index]
        return before.second.toward(after.second, (cursor - before.first).toFloat() / (after.first - before.first))
    }

    companion object {
        fun resolve(
            inputs: List<ReplayShieldPlacementReview>?,
            clock: ReplayCalibratedVideoClock,
            appearance: Long,
            clear: Long,
        ): ReplayReviewedShieldTrack? {
            if (inputs == null || inputs.size !in 1..48) return null
            var last = appearance - 1
            val samples = inputs.map { sample ->
                val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
                if (at <= last || at >= clear || !sample.bounds.isValid()) return null
                last = at
                at to sample.bounds
            }
            return ReplayReviewedShieldTrack(samples)
        }
    }
}
