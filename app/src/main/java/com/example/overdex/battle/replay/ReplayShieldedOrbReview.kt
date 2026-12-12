package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Screen-relative silhouette from the original charge playback. */
@Serializable
data class ReplayReviewedChargeOrb(
    val centerX: Float,
    val centerY: Float,
    val diameter: Float,
    val opacity: Float,
) {
    internal fun isValid(): Boolean {
        val radius = diameter / 2
        return diameter in 0.01f..0.60f && opacity in 0.01f..1f &&
            centerX in -radius..(1f + radius) && centerY in -radius..(1f + radius)
    }

    internal fun toward(next: ReplayReviewedChargeOrb, fraction: Float) = ReplayReviewedChargeOrb(
        centerX + (next.centerX - centerX) * fraction,
        centerY + (next.centerY - centerY) * fraction,
        diameter + (next.diameter - diameter) * fraction,
        opacity + (next.opacity - opacity) * fraction,
    )
}

/** Separate visibility windows retain occlusion and camera gaps between positive observations. */
@Serializable
data class ReplayShieldedOrbReview(val windows: List<Window>) {
    @Serializable
    data class Window(val frames: List<Frame>, val firstClearVideoNanos: Long)

    @Serializable
    data class Frame(val videoNanos: Long, val orb: ReplayReviewedChargeOrb)

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        releaseAt: Long,
        shieldClearAt: Long,
        handoffAt: Long,
    ): ReplayReviewedChargeOrbTrack? {
        if (windows.size !in 1..3) return null
        var earliest = releaseAt
        val latest = minOf(shieldClearAt + MAX_RESIDUE_NANOS, handoffAt)
        val resolved = windows.map { window ->
            val clear = clock.nativeVideoToArchiveNanos(window.firstClearVideoNanos) ?: return null
            if (window.frames.size !in 1..90 || clear <= earliest || clear > latest) return null
            var previous = earliest - 1
            val samples = window.frames.map { frame ->
                val at = clock.nativeVideoToArchiveNanos(frame.videoNanos) ?: return null
                if (at <= previous || at >= clear || !frame.orb.isValid()) return null
                previous = at
                ReplayReviewedChargeOrbTrack.Sample(at, frame.orb)
            }
            if (clear - previous > MAX_ORB_SAMPLE_GAP_NANOS) return null
            earliest = clear
            ReplayReviewedChargeOrbTrack.Window(samples, clear)
        }
        return ReplayReviewedChargeOrbTrack(resolved)
    }

    private companion object {
        const val MAX_RESIDUE_NANOS = 550_000_000L
    }
}

internal class ReplayReviewedChargeOrbTrack(private val windows: List<Window>) {
    internal data class Sample(val at: Long, val orb: ReplayReviewedChargeOrb)
    internal data class Window(val samples: List<Sample>, val clearAt: Long)

    fun at(cursor: Long): ReplayReviewedChargeOrb? {
        val window = windows.firstOrNull { cursor in it.samples.first().at until it.clearAt } ?: return null
        val found = window.samples.binarySearchBy(cursor, selector = Sample::at)
        if (found >= 0) return window.samples[found].orb
        val index = -found - 2
        val before = window.samples[index]
        if (cursor - before.at >= MAX_ORB_SAMPLE_GAP_NANOS) return null
        val after = window.samples.getOrNull(index + 1)
            ?.takeIf { it.at - before.at <= MAX_ORB_SAMPLE_GAP_NANOS } ?: return before.orb
        return before.orb.toward(after.orb, (cursor - before.at).toFloat() / (after.at - before.at))
    }
}

private const val MAX_ORB_SAMPLE_GAP_NANOS = 85_000_000L
