package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Measured viewport positions during and immediately after a reviewed arrival. */
@Serializable
data class ReplayReplacementFramingReview(
    val opponentBody: List<BodySample> = emptyList(),
    val playerRightEdge: List<ReplayReplacementArrivalReview.EdgeSample> = emptyList(),
    val opponentOcclusion: ReplayReplacementArrivalReview.VideoInterval? = null,
    val playerPartialView: PlayerPartialView? = null,
) {
    @Serializable
    data class BodySample(val videoNanos: Long, val centerX: Float, val groundY: Float, val scale: Float)

    @Serializable
    data class PlayerPartialView(val startVideoNanos: Long, val clearVideoNanos: Long, val maxRightX: Float)

    internal fun resolve(
        sendIn: ReplaySendInVisualInterval,
        matchEnd: Long,
        videoToArchive: (Long) -> Long?,
    ): ReplayReplacementFraming? {
        if (opponentBody.isEmpty() && playerRightEdge.isEmpty()) return null
        val settled = sendIn.settledAtNanos
        val lastAllowed = minOf(settled + MAX_RECORDED_SETTLING_TAIL, matchEnd - 1)
        fun time(pts: Long) = videoToArchive(pts)?.takeIf { it in sendIn.ballClearAtNanos..lastAllowed }
        if (opponentBody.size > 40 || playerRightEdge.size > 40) return null
        val body = opponentBody.map { sample ->
            val at = time(sample.videoNanos)?.takeIf { it >= sendIn.spriteAtNanos } ?: return null
            if (sample.centerX !in .05f..0.95f || sample.groundY !in .20f..0.95f || sample.scale !in .5f..2f) return null
            at to ReplayReplacementBodyPlacement(sample.centerX, sample.groundY, sample.scale)
        }
        val player = playerRightEdge.map { sample ->
            val at = time(sample.videoNanos) ?: return null
            if (sample.rightX !in .01f..1f) return null
            at to sample.rightX
        }
        if (!body.spansReturn(settled) || !player.spansReturn(settled)) return null
        val hidden = opponentOcclusion?.let { interval ->
            val from = time(interval.startVideoNanos) ?: return null
            val clear = time(interval.endVideoNanos) ?: return null
            if (from < sendIn.spriteAtNanos || from >= clear || clear != body.firstOrNull()?.first) return null
            from until clear
        }
        val partial = playerPartialView?.let { interval ->
            val from = time(interval.startVideoNanos) ?: return null
            val clear = time(interval.clearVideoNanos) ?: return null
            if (from >= clear || clear != player.firstOrNull()?.first || interval.maxRightX !in .01f..0.5f) return null
            (from until clear) to interval.maxRightX
        }
        return ReplayReplacementFraming(body, player, hidden, partial, settled)
    }

    private fun List<Pair<Long, *>>.spansReturn(settled: Long): Boolean = isEmpty() ||
        (size >= 2 && first().first <= settled && last().first >= settled && zipWithNext().all { (a, b) ->
            b.first - a.first in 1..MAX_SAMPLE_GAP
        })

    private companion object {
        const val MAX_SAMPLE_GAP = 250_000_000L
        const val MAX_RECORDED_SETTLING_TAIL = 500_000_000L
    }
}

data class ReplayReplacementBodyPlacement(val centerX: Float, val groundY: Float, val scale: Float)

data class ReplayReplacementFramingFrame(
    val opponentBody: ReplayReplacementBodyPlacement?,
    val hideOpponentBody: Boolean,
    val playerRightEdgeX: Float?,
    val playerRightEdgeLimitX: Float?,
    val opponentNeutralBody: ReplayReplacementBodyPlacement?,
    val playerNeutralRightEdgeX: Float?,
    /** Blend source framing back to the authored ordinary framing on the way out. */
    val neutralAlignment: Float,
)

internal class ReplayReplacementFraming(
    private val body: List<Pair<Long, ReplayReplacementBodyPlacement>>,
    private val player: List<Pair<Long, Float>>,
    private val opponentOcclusion: LongRange?,
    private val playerPartialView: Pair<LongRange, Float>?,
    private val settled: Long,
) {
    fun frameAt(cursor: Long): ReplayReplacementFramingFrame? {
        val opponentBody = body.at(cursor) { before, after, fraction ->
            ReplayReplacementBodyPlacement(lerp(before.centerX, after.centerX, fraction),
                lerp(before.groundY, after.groundY, fraction), lerp(before.scale, after.scale, fraction))
        }
        val rightEdge = player.at(cursor, ::lerp)
        val rightLimit = playerPartialView?.takeIf { cursor in it.first }?.second
        val hidesBody = opponentOcclusion?.contains(cursor) == true
        if (opponentBody == null && rightEdge == null && rightLimit == null && !hidesBody) return null
        val last = maxOf(body.lastOrNull()?.first ?: settled, player.lastOrNull()?.first ?: settled)
        val alignment = if (last <= settled) 1f else
            ((cursor - settled).toFloat() / (last - settled)).coerceIn(0f, 1f)
        return ReplayReplacementFramingFrame(opponentBody, hidesBody, rightEdge, rightLimit, body.lastOrNull()?.second,
            player.lastOrNull()?.second, alignment)
    }

    private fun <T> List<Pair<Long, T>>.at(cursor: Long, interpolate: (T, T, Float) -> T): T? {
        if (isEmpty() || cursor !in first().first..last().first) return null
        val index = binarySearchBy(cursor) { it.first }
        if (index >= 0) return this[index].second
        val after = this[-index - 1]
        val before = this[-index - 2]
        val fraction = (cursor - before.first).toFloat() / (after.first - before.first)
        return interpolate(before.second, after.second, fraction)
    }

    private fun lerp(before: Float, after: Float, fraction: Float) = before + (after - before) * fraction
}
