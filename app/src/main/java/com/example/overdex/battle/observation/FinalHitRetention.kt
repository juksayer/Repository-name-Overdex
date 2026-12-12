package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.CompleteHpBarObserved

/** Chooses which source frames and readings get space in the bounded final-hit rings. */
internal data class FinalHitRetention(
    private val faintAt: Long = 0L,
    private val player: Candidate? = null,
    private val opponent: Candidate? = null,
) {
    internal data class Candidate(val at: Long, val appearanceAt: Long?)

    fun confirmed(at: Long) = if (at > faintAt) copy(faintAt = at) else this

    fun consider(hp: CompleteHpBarObserved, at: Long): FinalHitRetention {
        if (at <= 0 || !isCompleteBarAttentionHint(hp)) return this
        val prior = if (hp.side == ActivePokemonSide.PLAYER) player else opponent
        if (prior != null && (at <= prior.at ||
                (at - prior.at < 3_000_000_000L && prior.appearanceAt == hp.appearanceStartedAtNanos))) return this
        val next = Candidate(at, hp.appearanceStartedAtNanos)
        return if (hp.side == ActivePokemonSide.PLAYER) copy(player = next) else copy(opponent = next)
    }

    fun priority(side: ActivePokemonSide?, at: Long, latestAt: Long, sampled: Boolean = true): Int {
        if (faintAt > 0 && latestAt - faintAt <= MAX_AGE && at - faintAt in -2_000_000_000L..500_000_000L)
            return CONFIRMED
        val candidate = when (side) {
            ActivePokemonSide.PLAYER -> player
            ActivePokemonSide.OPPONENT -> opponent
            null -> null
        } ?: return ORDINARY
        val offset = at - candidate.at
        // Keep all target-side crops at the color change, plus spaced crops of the preceding sliver
        // and following departure. This leaves room for the latest frames even on a small device.
        return if (latestAt - candidate.at <= MAX_AGE && offset in -750_000_000L..2_250_000_000L &&
            (sampled || offset in -250_000_000L..250_000_000L)) PROVISIONAL else ORDINARY
    }

    companion object {
        const val ORDINARY = 0
        private const val PROVISIONAL = 1
        private const val CONFIRMED = 2
        private const val MAX_AGE = 15_000_000_000L

        /** The latest ordinary tail rolls normally. Only confirmed evidence may displace a pending candidate. */
        inline fun <T> evictionIndex(items: List<T>, incoming: Int, priority: (T) -> Int): Int {
            var lower = -1
            for (i in items.indices) {
                val p = priority(items[i])
                if (p == ORDINARY) return i
                if (lower < 0 && p < incoming) lower = i
            }
            return lower
        }
    }
}
