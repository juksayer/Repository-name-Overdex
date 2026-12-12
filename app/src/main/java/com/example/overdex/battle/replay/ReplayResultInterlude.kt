package com.example.overdex.battle.replay

import kotlinx.serialization.Serializable

/** Reviewed caption and reward timing on the original result recording. */
@Serializable
data class ReplayResultInterludeReview(
    val captionFullVideoNanos: Long,
    val captionFadeVideoNanos: Long,
    val captionClearVideoNanos: Long,
    val rewardStartVideoNanos: Long,
    val rewardSolidVideoNanos: Long,
    val rewardClearVideoNanos: Long,
    val captionReturnVideoNanos: Long,
    val captionReturnFullVideoNanos: Long,
    val rewardKind: ReplayResultRewardKind,
    val value: Int? = null,
    val valueVideoNanos: Long? = null,
    val pulseEndVideoNanos: Long? = null,
    val shadeStartVideoNanos: Long? = null,
    val shadeClearVideoNanos: Long? = null,
    /** Embedded Android screen recorder elapsed-realtime timestamp at video PTS zero. */
    val recordingMonotonicOffsetNanos: Long? = null,
    val recordingClockSha256: String? = null,
) {
    internal fun resolve(
        clock: ReplayCalibratedVideoClock,
        captionNanos: Long,
        resultAtNanos: Long,
    ): ReplayResultInterlude? {
        val offset = recordingMonotonicOffsetNanos
        if ((offset == null) != (recordingClockSha256 == null) ||
            offset != null && (!clock.supportsResultRecordingOffset(offset) ||
                recordingClockSha256?.matches(SHA_256) != true)) return null
        fun map(time: Long) = clock.resultDecorationTimeNanos(time, offset)
        val captionFull = map(captionFullVideoNanos) ?: return null
        val captionFade = map(captionFadeVideoNanos) ?: return null
        val captionClear = map(captionClearVideoNanos) ?: return null
        val rewardStart = map(rewardStartVideoNanos) ?: return null
        val rewardSolid = map(rewardSolidVideoNanos) ?: return null
        val rewardClear = map(rewardClearVideoNanos) ?: return null
        val captionReturn = map(captionReturnVideoNanos) ?: return null
        val captionReturnFull = map(captionReturnFullVideoNanos) ?: return null
        if (captionFull !in (captionNanos + 1)..captionFade ||
            captionFade >= captionClear || captionClear > rewardStart || rewardStart >= rewardSolid ||
            rewardSolid >= rewardClear || rewardClear > captionReturn || captionReturn >= captionReturnFull ||
            captionReturnFull - captionNanos !in 1..12_000_000_000L ||
            captionReturnFull - resultAtNanos > 8_000_000_000L) return null

        val pulseEnd = pulseEndVideoNanos?.let { map(it) ?: return null }
        if (pulseEnd != null && pulseEnd !in (rewardSolid + 1)..rewardClear) return null
        val valueAt = valueVideoNanos?.let { map(it) ?: return null }
        if ((value == null) != (valueAt == null) || value != null && valueAt != null &&
            (rewardKind != ReplayResultRewardKind.LEAGUE_MEDAL || value !in 1..9_999_999 ||
                valueAt !in rewardStart until rewardClear)) return null
        val shadeStart = shadeStartVideoNanos?.let { map(it) ?: return null }
        val shadeClear = shadeClearVideoNanos?.let { map(it) ?: return null }
        if ((shadeStart == null) != (shadeClear == null) || shadeStart != null && shadeClear != null &&
            (shadeStart !in captionNanos..rewardStart ||
                shadeClear !in rewardClear..(captionReturnFull + 2_000_000_000L))) return null
        val shade = if (shadeStart != null && shadeClear != null) shadeStart..shadeClear else null
        return ReplayResultInterlude(captionFull, captionFade, captionClear, rewardStart, rewardSolid,
            rewardClear, captionReturn, captionReturnFull, rewardKind, value, valueAt, pulseEnd, shade)
    }

    private companion object { val SHA_256 = Regex("[a-f0-9]{64}") }
}

@Serializable
enum class ReplayResultRewardKind { LEAGUE_MEDAL, FAST_TM }

data class ReplayResultRewardFrame(
    val kind: ReplayResultRewardKind,
    val alpha: Float,
    val pulseProgress: Float? = null,
    val value: Int? = null,
)

internal data class ReplayResultInterlude(
    private val captionFullAt: Long,
    private val captionFadeAt: Long,
    private val captionClearAt: Long,
    private val rewardStartAt: Long,
    private val rewardSolidAt: Long,
    private val rewardClearAt: Long,
    private val captionReturnAt: Long,
    private val captionReturnFullAt: Long,
    private val rewardKind: ReplayResultRewardKind,
    private val value: Int?,
    private val valueAt: Long?,
    private val pulseEndAt: Long?,
    private val shade: LongRange?,
) {
    val visibleThroughNanos: Long get() = maxOf(captionReturnFullAt, shade?.last ?: captionReturnFullAt)

    fun at(cursor: Long, captionAt: Long, caption: String): ReplayResultVisualFrame {
        val shadeAlpha = shade?.takeIf { cursor in it }?.let { interval ->
            val entering = if (cursor >= rewardStartAt) 1f else fraction(cursor, interval.first, rewardStartAt)
            val leaving = if (cursor < rewardClearAt) 1f else 1f - fraction(cursor, rewardClearAt, interval.last)
            minOf(entering, leaving) * .4f
        } ?: 0f
        if (cursor in rewardStartAt until rewardClearAt) {
            val pulse = pulseEndAt?.takeIf { cursor in rewardSolidAt until it }
                ?.let { fraction(cursor, rewardSolidAt, it) }
            val frame = ReplayResultRewardFrame(rewardKind, reveal(cursor, rewardStartAt, rewardSolidAt),
                pulse, value?.takeIf { valueAt != null && cursor >= valueAt })
            return ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_REWARD, shadeAlpha = shadeAlpha, reward = frame)
        }
        val alpha = when {
            cursor >= captionReturnAt -> reveal(cursor, captionReturnAt, captionReturnFullAt)
            cursor >= captionClearAt -> return ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_FIELD,
                shadeAlpha = shadeAlpha)
            cursor >= captionFadeAt -> 1f - fraction(cursor, captionFadeAt, captionClearAt)
            else -> reveal(cursor, captionAt, captionFullAt)
        }
        return ReplayResultVisualFrame(ReplayResultVisualPhase.RESULT_CAPTION, caption = caption,
            captionAlpha = alpha, shadeAlpha = shadeAlpha)
    }

    private fun reveal(cursor: Long, start: Long, end: Long) = .12f + .88f * fraction(cursor, start, end)

    private fun fraction(cursor: Long, start: Long, end: Long): Float =
        if (end <= start) 1f else ((cursor - start).toDouble() / (end - start)).coerceIn(0.0, 1.0).toFloat()
}
