package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

@Serializable
data class ReplayReplacementCircle(
    val centerX: Float,
    val centerY: Float,
    val diameter: Float,
    val opacity: Float = 1f,
) {
    internal fun isVisible(): Boolean {
        val radius = diameter / 2
        return diameter in 0.006f..0.80f && opacity in 0.01f..1f &&
            centerX in -radius..(1f + radius) && centerY in -radius..(1f + radius)
    }

    internal fun toward(next: ReplayReplacementCircle, progress: Float) = ReplayReplacementCircle(
        centerX + (next.centerX - centerX) * progress,
        centerY + (next.centerY - centerY) * progress,
        diameter + (next.diameter - diameter) * progress,
        opacity + (next.opacity - opacity) * progress,
    )
}

@Serializable
data class ReplayOpponentReplacementMotionReview(
    val bannerClearVideoNanos: Long? = null,
    val ball: List<CircleSample>? = null,
    val departureBloom: List<CircleSample>? = null,
    val bloomClearVideoNanos: Long? = null,
    val outgoingBar: List<ReplayHpPlacementReview.Sample>? = null,
    val outgoingBarFadeVideoNanos: Long? = null,
    val pendingOrange: List<FillSample>? = null,
    val incomingBar: List<ReplayHpPlacementReview.Sample>? = null,
    val incomingGreen: List<FillSample>? = null,
    val controls: Controls? = null,
    val arrival: ReplayReplacementArrivalReview? = null,
) {
    @Serializable
    data class CircleSample(val videoNanos: Long, val circle: ReplayReplacementCircle)

    @Serializable
    data class FillSample(val videoNanos: Long, val fraction: Float)

    @Serializable
    data class Controls(val fadeVideoNanos: Long, val hiddenVideoNanos: Long, val returnVideoNanos: Long, val brightVideoNanos: Long)

    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        sendIn: ReplaySendInVisualInterval,
        ballCountDropAtNanos: Long,
        departureAtNanos: Long,
        emptyHpAtNanos: Long,
        hpClearAtNanos: Long,
        hpReturnAtNanos: Long,
        afterHpFraction: Float,
    ): ReplayOpponentReplacementMotion {
        val clear = bloomClearVideoNanos?.let(clock::nativeVideoToArchiveNanos)
            ?.takeIf { it in sendIn.clearAtNanos until sendIn.ballAtNanos }
        return ReplayOpponentReplacementMotion(
            bannerClearAtNanos = bannerClearVideoNanos?.let(clock::nativeVideoToArchiveNanos)
                ?.takeIf { it in sendIn.spriteAtNanos..sendIn.settledAtNanos },
            ball = resolveCircles(ball, clock, sendIn.ballAtNanos, sendIn.ballClearAtNanos),
            departureBloom = clear?.let { resolveCircles(departureBloom, clock, departureAtNanos - 250_000_000L, it) },
            outgoingBar = ReplayHpPlacementReview.resolve(
                outgoingBar, clock, ballCountDropAtNanos, hpClearAtNanos, emptyList(),
            ),
            outgoingBarFadeAtNanos = outgoingBarFadeVideoNanos?.let(clock::nativeVideoToArchiveNanos)
                ?.takeIf { it in emptyHpAtNanos until hpClearAtNanos && hpClearAtNanos - it <= 250_000_000L },
            pendingOrange = resolveFill(pendingOrange, clock, ballCountDropAtNanos, emptyHpAtNanos, 0.001f..1f),
            incomingBar = ReplayHpPlacementReview.resolve(incomingBar, clock, hpReturnAtNanos, sendIn.settledAtNanos, emptyList()),
            incomingGreen = resolveFill(incomingGreen, clock, hpReturnAtNanos, sendIn.settledAtNanos,
                (afterHpFraction - 0.05f).coerceAtLeast(0.5f)..(afterHpFraction + 0.05f).coerceAtMost(1f)),
            controls = controls?.let {
                val fade = clock.nativeVideoToArchiveNanos(it.fadeVideoNanos) ?: return@let null
                val hidden = clock.nativeVideoToArchiveNanos(it.hiddenVideoNanos) ?: return@let null
                val returning = clock.nativeVideoToArchiveNanos(it.returnVideoNanos) ?: return@let null
                val bright = clock.nativeVideoToArchiveNanos(it.brightVideoNanos) ?: return@let null
                if (fade in ballCountDropAtNanos until departureAtNanos && hidden in (fade + 1)..departureAtNanos &&
                    returning in sendIn.spriteAtNanos until sendIn.settledAtNanos &&
                    bright in (returning + 1)..sendIn.settledAtNanos) ReplayReplacementControls(fade, hidden, returning, bright)
                else null
            },
            arrival = arrival?.resolve(clock, sendIn, ballCountDropAtNanos, hpReturnAtNanos),
        )
    }

    private fun resolveFill(
        input: List<FillSample>?,
        clock: ReplayCalibratedVideoClock,
        start: Long,
        clear: Long,
        acceptedFractions: ClosedFloatingPointRange<Float>,
    ): ReplayReplacementHpFill? {
        if (input == null || input.size !in 1..60) return null
        var previous = start - 1
        val samples = input.map { sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            if (at <= previous || at >= clear || sample.fraction !in acceptedFractions) return null
            previous = at
            at to sample.fraction
        }
        return ReplayReplacementHpFill(samples, clear)
    }

    private fun resolveCircles(
        input: List<CircleSample>?,
        clock: ReplayCalibratedVideoClock,
        start: Long,
        clear: Long,
    ): ReplayReplacementCircleTrack? {
        if (input == null || input.size !in 2..60) return null
        var previous = start - 1
        val samples = input.map { sample ->
            val at = clock.nativeVideoToArchiveNanos(sample.videoNanos) ?: return null
            if (at <= previous || at >= clear || !sample.circle.isVisible()) return null
            previous = at
            ReplayReplacementCircleTrack.Sample(at, sample.circle)
        }
        if (clear - previous > MAX_SAMPLE_GAP_NANOS) return null
        return ReplayReplacementCircleTrack(samples, clear)
    }
}

internal data class ReplayOpponentReplacementMotion(
    val bannerClearAtNanos: Long?,
    val ball: ReplayReplacementCircleTrack?,
    val departureBloom: ReplayReplacementCircleTrack?,
    val outgoingBar: ReplayReviewedHpTrack?,
    val outgoingBarFadeAtNanos: Long?,
    val pendingOrange: ReplayReplacementHpFill?,
    val incomingBar: ReplayReviewedHpTrack?,
    val incomingGreen: ReplayReplacementHpFill?,
    val controls: ReplayReplacementControls?,
    val arrival: ReplayReplacementArrival?,
)

internal data class ReplayReplacementControls(val fade: Long, val hidden: Long, val returning: Long, val bright: Long) {
    fun opacityAt(cursor: Long): Float = when {
        cursor < fade || cursor >= bright -> 1f
        cursor < hidden -> (hidden - cursor).toFloat() / (hidden - fade)
        cursor < returning -> 0f
        else -> (cursor - returning).toFloat() / (bright - returning)
    }
}

internal class ReplayReplacementCircleTrack(
    private val samples: List<Sample>,
    private val clear: Long,
) {
    internal data class Sample(val at: Long, val circle: ReplayReplacementCircle)

    fun at(cursor: Long): ReplayReplacementCircle? {
        if (cursor !in samples.first().at until clear) return null
        val index = samples.binarySearchBy(cursor, selector = Sample::at)
        if (index >= 0) return samples[index].circle
        val before = samples[-index - 2]
        if (cursor - before.at > MAX_SAMPLE_GAP_NANOS) return null
        val next = samples.getOrNull(-index - 1)?.takeIf { it.at - before.at <= MAX_SAMPLE_GAP_NANOS }
        return if (next == null) before.circle
            else before.circle.toward(next.circle, (cursor - before.at).toFloat() / (next.at - before.at))
    }
}

internal class ReplayReplacementHpFill(private val samples: List<Pair<Long, Float>>, private val clear: Long) {
    fun at(cursor: Long): Float? {
        if (cursor !in samples.first().first until clear) return null
        val index = samples.binarySearchBy(cursor) { it.first }
        if (index >= 0) return samples[index].second
        val before = samples[-index - 2]
        if (cursor - before.first > MAX_SAMPLE_GAP_NANOS) return null
        val after = samples.getOrNull(-index - 1)?.takeIf { it.first - before.first <= MAX_SAMPLE_GAP_NANOS }
        return if (after == null) before.second
            else before.second + (after.second - before.second) * ((cursor - before.first).toFloat() / (after.first - before.first))
    }
}

data class ReplayReplacementHpFrame(
    val species: String,
    val state: ReplayHpState,
    val placement: ReplayReviewedHpPlacement?,
    val opacity: Float = 1f,
)

data class ReplayOpponentReplacementFrame(
    val pokeBalls: Int,
    val badgeSpecies: String,
    val hp: ReplayReplacementHpFrame?,
    val ball: ReplayReplacementCircle?,
    val departureBloom: ReplayReplacementCircle?,
    val usesMeasuredBall: Boolean,
    val landing: ReplayReplacementCircle?,
    val controlsOpacity: Float = 1f,
    val arrivalPose: ReplayReplacementArrivalPose? = null,
    val incomingHpNeutralPlacement: ReplayReviewedHpPlacement? = null,
    val playerHpPlacement: ReplayReviewedHpPlacement? = null,
    val playerHpNeutralPlacement: ReplayReviewedHpPlacement? = null,
    val playerRightEdgeFraction: Float? = null,
    val lightCenter: ReplayReplacementScreenPoint? = null,
    val hidesOpponentDecisionTimer: Boolean = false,
)

private const val MAX_SAMPLE_GAP_NANOS = 90_000_000L
