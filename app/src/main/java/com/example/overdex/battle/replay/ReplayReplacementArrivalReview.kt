package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Visual growth, camera travel and confirmed foreground visibility in the same handoff. */
@Serializable
data class ReplayReplacementArrivalReview(
    val body: List<BodySample>,
    val fullGrowthVideoNanos: Long,
    val ordinaryHpFillVideoNanos: Long,
    val panStartVideoNanos: Long,
    val firstNeutralVideoNanos: Long,
    val playerOffscreen: VideoInterval? = null,
    val noOpponentTimer: VideoInterval? = null,
    val playerBar: List<ReplayHpPlacementReview.Sample>? = null,
    val playerRightEdge: List<EdgeSample>? = null,
    val lightCenter: ReplayReplacementScreenPoint? = null,
) {
    @Serializable
    data class BodySample(val videoNanos: Long, val centerX: Float, val centerY: Float, val scale: Float)

    @Serializable
    data class EdgeSample(val videoNanos: Long, val rightX: Float)

    @Serializable
    data class VideoInterval(val startVideoNanos: Long, val endVideoNanos: Long) {
        internal fun resolve(clock: ReplayCalibratedVideoClock, start: Long, end: Long): LongRange? {
            val from = clock.nativeVideoToArchiveNanos(startVideoNanos) ?: return null
            val to = clock.nativeVideoToArchiveNanos(endVideoNanos) ?: return null
            return (from until to).takeIf { from in start until end && to in (from + 1)..end }
        }
    }

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        sendIn: ReplaySendInVisualInterval,
        ballCountDropAtNanos: Long,
        hpReturnAtNanos: Long,
    ): ReplayReplacementArrival? {
        if (body.size !in 3..90) return null
        val end = sendIn.settledAtNanos
        val start = sendIn.spriteAtNanos
        val grown = clock.nativeVideoToArchiveNanos(fullGrowthVideoNanos)
            ?.takeIf { it in (start + 1) until end } ?: return null
        val normalHp = clock.nativeVideoToArchiveNanos(ordinaryHpFillVideoNanos)
            ?.takeIf { it in maxOf(grown, hpReturnAtNanos) until end } ?: return null
        val panStart = clock.nativeVideoToArchiveNanos(panStartVideoNanos)
            ?.takeIf { it in normalHp until end } ?: return null
        val firstNeutral = clock.nativeVideoToArchiveNanos(firstNeutralVideoNanos)
            ?.takeIf { it in (panStart + 1)..end } ?: return null
        val offscreen = playerOffscreen?.resolve(clock, ballCountDropAtNanos, end)
        var previous = start - 1
        val points = body.map { point ->
            val at = clock.nativeVideoToArchiveNanos(point.videoNanos) ?: return null
            if (at <= previous || at > end || at - previous > MAX_BODY_SAMPLE_SPAN ||
                point.centerX !in 0.15f..0.90f || point.centerY !in 0.25f..0.9f ||
                point.scale !in 0.07f..1.15f) return null
            previous = at
            ReplayReplacementArrival.Point(at, point.centerX, point.centerY, point.scale)
        }
        if (points.first().at != start || points.last().at != end ||
            points.first().scale >= points.last().scale || points.last().scale !in .50f..1.05f ||
            points.none { it.at == grown && it.scale in .92f..1.15f }) return null
        return ReplayReplacementArrival(
            points = points,
            fullGrowthAtNanos = grown,
            ordinaryHpFillAtNanos = normalHp,
            panStartAtNanos = panStart,
            firstNeutralAtNanos = firstNeutral,
            playerOffscreen = offscreen,
            noOpponentTimer = noOpponentTimer?.resolve(clock, ballCountDropAtNanos, end),
            playerBar = ReplayHpPlacementReview.resolve(playerBar, clock, ballCountDropAtNanos, end, emptyList()),
            playerRightEdge = resolvePlayerEdges(clock, ballCountDropAtNanos, end, offscreen),
            lightCenter = lightCenter?.takeIf { it.x in .15f..0.90f && it.y in .25f..0.9f },
        )
    }

    private fun resolvePlayerEdges(
        clock: ReplayCalibratedVideoClock,
        start: Long,
        end: Long,
        offscreen: LongRange?,
    ): ReplayReplacementPlayerEdge? {
        val input = playerRightEdge ?: return null
        if (offscreen == null || input.size !in 3..90) return null
        val beforeExit = input.first().rightX.takeIf { it in .16f..0.9f } ?: return null
        val afterReturn = input.last().rightX.takeIf { it in .16f..0.9f } ?: return null
        var previous = start - 1
        val samples = input.map { sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            val reference = if (at < offscreen.first) beforeExit else afterReturn
            if (at <= previous || at > end || sample.rightX !in 0f..reference * 1.15f ||
                (at in offscreen && sample.rightX != 0f)) return null
            previous = at
            at to sample.rightX / reference
        }
        if (samples.last().first != end || samples.none { it.first in offscreen && it.second == 0f }) return null
        return ReplayReplacementPlayerEdge(samples)
    }

    private companion object {
        private const val MAX_BODY_SAMPLE_SPAN = 220_000_000L
    }
}

internal class ReplayReplacementArrival(
    private val points: List<Point>,
    private val fullGrowthAtNanos: Long,
    val ordinaryHpFillAtNanos: Long,
    private val panStartAtNanos: Long,
    private val firstNeutralAtNanos: Long,
    val playerOffscreen: LongRange?,
    val noOpponentTimer: LongRange?,
    val playerBar: ReplayReviewedHpTrack?,
    val playerRightEdge: ReplayReplacementPlayerEdge?,
    val lightCenter: ReplayReplacementScreenPoint?,
) {
    internal data class Point(val at: Long, val x: Float, val y: Float, val scale: Float)

    fun poseAt(cursor: Long): ReplayReplacementArrivalPose? {
        if (cursor !in points.first().at..points.last().at) return null
        val index = points.binarySearchBy(cursor, selector = Point::at)
        val point = if (index >= 0) points[index] else {
            val after = points[-index - 1]
            val before = points[-index - 2]
            val fraction = (cursor - before.at).toFloat() / (after.at - before.at)
            Point(cursor, before.x + (after.x - before.x) * fraction,
                before.y + (after.y - before.y) * fraction, before.scale + (after.scale - before.scale) * fraction)
        }
        val rest = points.last()
        val alignment = ((cursor - panStartAtNanos).toFloat() / (firstNeutralAtNanos - panStartAtNanos))
            .coerceIn(0f, 1f)
        val opacity = if (cursor >= fullGrowthAtNanos) 1f else (.30f + point.scale * .70f).coerceAtMost(1f)
        return ReplayReplacementArrivalPose(point.x, point.y, point.scale, rest.x, rest.y, alignment,
            point.scale / rest.scale, opacity)
    }
}

internal class ReplayReplacementPlayerEdge(private val samples: List<Pair<Long, Float>>) {
    fun fractionAt(cursor: Long): Float? {
        if (cursor !in samples.first().first..samples.last().first) return null
        val index = samples.binarySearchBy(cursor) { it.first }
        if (index >= 0) return samples[index].second
        val after = samples[-index - 1]
        val before = samples[-index - 2]
        if (after.first - before.first > 250_000_000L) return null
        return before.second + (after.second - before.second) * ((cursor - before.first).toFloat() / (after.first - before.first))
    }
}

@Serializable
data class ReplayReplacementScreenPoint(val x: Float, val y: Float)

data class ReplayReplacementArrivalPose(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
    val neutralCenterX: Float,
    val neutralCenterY: Float,
    val neutralAlignment: Float,
    val renderScale: Float,
    val opacity: Float,
) {
    val offsetFromNeutralX: Float get() = centerX - neutralCenterX
    val offsetFromNeutralY: Float get() = centerY - neutralCenterY
}
