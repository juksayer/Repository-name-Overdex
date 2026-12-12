package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Reviewed foreground body placement for an already verified stalled receiving exchange. */
@Serializable
data class ReplayStalledPlayerBodyReview(val samples: List<Sample>) {
    /** Desired envelope of the unrotated visible art, in fractions of the final viewport. */
    @Serializable
    data class Sample(
        val videoNanos: Long,
        val centerX: Float,
        val centerY: Float,
        val width: Float,
        val height: Float,
        val rotationDegrees: Float = 0f,
    )

    internal fun resolve(
        exchange: ReplayStalledReceivingChargeInterval,
        visualTime: (Long) -> Long?,
    ): ReplayStalledPlayerBodyTrack? = resolve(
        Window(
            exchange.firstReleaseAtNanos, exchange.firstCloseCameraAtNanos, exchange.firstSpendAtNanos,
            exchange.secondReleaseAtNanos, exchange.secondImpactAtNanos, exchange.wideCameraAtNanos,
            exchange.faintStartAtNanos, exchange.faintClearAtNanos,
        ),
        visualTime,
    )

    internal data class Window(
        val firstRelease: Long,
        val firstClose: Long,
        val firstSpend: Long,
        val secondRelease: Long,
        val secondImpact: Long,
        val wide: Long,
        val faintStart: Long,
        val faintClear: Long,
    )

    internal fun resolve(window: Window, visualTime: (Long) -> Long?): ReplayStalledPlayerBodyTrack? {
        val mandatory = listOf(window.firstRelease, window.firstClose, window.firstSpend, window.secondRelease,
            window.secondImpact, window.wide, window.faintStart)
        if (samples.size !in (mandatory.size + 1)..40 ||
            samples.zipWithNext().any { (before, after) -> before.videoNanos >= after.videoNanos }) return null
        val timed = samples.map { sample ->
            val at = visualTime(sample.videoNanos)?.takeIf { it in window.firstRelease until window.faintClear }
                ?: return null
            if (sample.centerX !in -.2f..1.2f || sample.centerY !in .2f..1.1f ||
                sample.width !in .10f..1.4f || sample.height !in 0.08f..0.90f ||
                sample.rotationDegrees !in -45f..45f ||
                (at < window.faintStart && sample.rotationDegrees != 0f)) return null
            val horizontalOverlap = minOf(1f, sample.centerX + sample.width / 2) -
                maxOf(0f, sample.centerX - sample.width / 2)
            val verticalOverlap = minOf(1f, sample.centerY + sample.height / 2) -
                maxOf(0f, sample.centerY - sample.height / 2)
            if (horizontalOverlap < .05f || verticalOverlap < .05f) return null
            at to ReplayStalledPlayerBodyFrame(sample.centerX, sample.centerY, sample.width, sample.height,
                sample.rotationDegrees)
        }
        if (!timed.map { it.first }.containsAll(mandatory) || timed.last().first <= window.faintStart ||
            window.faintClear - timed.last().first > MAX_CLEAR_BRACKET_NANOS) return null
        if (timed.zipWithNext().any { (before, after) ->
                val gap = after.first - before.first
                gap <= 0L || (gap > MAX_MOTION_GAP_NANOS &&
                    (before.first < window.firstSpend || after.first > window.secondRelease ||
                        before.second != after.second))
            }) return null
        return ReplayStalledPlayerBodyTrack(timed, window.faintClear)
    }

    companion object {
        private const val MAX_MOTION_GAP_NANOS = 250_000_000L
        private const val MAX_CLEAR_BRACKET_NANOS = 120_000_000L
    }
}

data class ReplayStalledPlayerBodyFrame(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val rotationDegrees: Float,
)

internal class ReplayStalledPlayerBodyTrack(
    private val samples: List<Pair<Long, ReplayStalledPlayerBodyFrame>>,
    private val clearAtNanos: Long,
) {
    fun at(cursor: Long): ReplayStalledPlayerBodyFrame? {
        if (cursor !in samples.first().first until clearAtNanos) return null
        val index = samples.binarySearchBy(cursor) { it.first }
        if (index >= 0) return samples[index].second
        val afterIndex = -index - 1
        val (firstTime, first) = samples[afterIndex - 1]
        // A frame still shows the last small body. The next source frame establishes its absence.
        val (secondTime, second) = samples.getOrNull(afterIndex) ?: return first
        if (first == second) return first
        val fraction = (cursor - firstTime).toFloat() / (secondTime - firstTime)
        fun interpolate(a: Float, b: Float) = a + (b - a) * fraction
        return ReplayStalledPlayerBodyFrame(
            interpolate(first.centerX, second.centerX), interpolate(first.centerY, second.centerY),
            interpolate(first.width, second.width), interpolate(first.height, second.height),
            interpolate(first.rotationDegrees, second.rotationDegrees),
        )
    }
}
