package com.example.overdex.battle.observation

internal enum class DroidballVisualHealth { INACTIVE, WAITING, FRESH, STALLED_SOURCE, STALLED_PUBLICATION }

/** Drives recovery from capture/publication progress, not from service liveness or an old replayed frame. */
internal class DroidballVisualWatchdog {
    private var expectedSince: Long? = null
    private var outageAttemptedAtPublication: Long? = null
    private var attemptedWithoutPublication = false

    fun health(now: Long, expected: Boolean, acquiredAt: Long?, publishedAt: Long?): DroidballVisualHealth {
        if (!expected) {
            expectedSince = null
            return DroidballVisualHealth.INACTIVE
        }
        val start = expectedSince ?: now.also { expectedSince = it }
        if (publishedAt != null && publishedAt >= start && now - publishedAt < GRACE_NANOS)
            return DroidballVisualHealth.FRESH
        if (now - maxOf(start, publishedAt ?: start) < GRACE_NANOS) return DroidballVisualHealth.WAITING
        return if (acquiredAt == null || now - acquiredAt >= GRACE_NANOS)
            DroidballVisualHealth.STALLED_SOURCE else DroidballVisualHealth.STALLED_PUBLICATION
    }

    fun mayRebind(publishedAt: Long?): Boolean =
        if (publishedAt == null) !attemptedWithoutPublication
        else outageAttemptedAtPublication != publishedAt

    fun attemptedRebind(publishedAt: Long?) {
        if (publishedAt == null) attemptedWithoutPublication = true
        else outageAttemptedAtPublication = publishedAt
    }

    companion object { const val GRACE_NANOS = 4_000_000_000L }
}
