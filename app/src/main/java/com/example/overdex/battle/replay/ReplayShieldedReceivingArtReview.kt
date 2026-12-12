package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

enum class ReplayReviewedShieldPlane { WIDE, CLOSE }

/** Camera views of one already-confirmed shield, independent of attack and resource timing. */
@Serializable
data class ReplayShieldedReceivingArtReview(val phases: List<Phase>) {
    @Serializable
    data class Phase(
        val startVideoNanos: Long,
        val clearVideoNanos: Long,
        val plane: ReplayReviewedShieldPlane,
        val wireframe: Boolean = false,
        val placements: List<ReplayShieldPlacementReview>,
    )

    internal fun resolve(
        start: Long,
        endExclusive: Long,
        toArchive: (Long) -> Long?,
    ): ReplayShieldedReceivingArt? {
        if (phases.size !in 1..8) return null
        var previousClear = start
        val resolved = phases.map { phase ->
            val from = toArchive(phase.startVideoNanos) ?: return null
            val clear = toArchive(phase.clearVideoNanos) ?: return null
            if (from < previousClear || from >= clear || clear > endExclusive) return null
            if (phase.placements.size !in 1..48 ||
                phase.placements.first().videoNanos != phase.startVideoNanos) return null
            var previousSample: Long? = null
            val placements = phase.placements.map { sample ->
                val at = toArchive(sample.videoNanos) ?: return null
                if (at !in from until clear || previousSample?.let { at <= it } == true ||
                    !sample.bounds.isValid()) return null
                previousSample = at
                at to sample.bounds
            }
            previousClear = clear
            ReplayShieldedReceivingArt.FramePhase(from until clear, phase.plane, phase.wireframe,
                ReplayReviewedShieldTrack(placements))
        }
        return ReplayShieldedReceivingArt(resolved)
    }
}

internal class ReplayShieldedReceivingArt(private val phases: List<FramePhase>) {
    internal data class FramePhase(
        val frames: LongRange,
        val plane: ReplayReviewedShieldPlane,
        val wireframe: Boolean,
        val placement: ReplayReviewedShieldTrack,
    )

    fun shieldAt(cursor: Long): ReplayProtectShield? {
        val phase = phases.firstOrNull { cursor in it.frames } ?: return null
        return ReplayProtectShield(
            defendingSide = "PLAYER",
            nanosSinceImpact = -1L,
            reviewedBounds = phase.placement.at(cursor),
            reviewedWireframe = phase.wireframe,
            reviewedPlane = phase.plane,
        )
    }
}
